package dev.harsh.illuminati.spike;

import static dev.harsh.illuminati.spike.Theme.BG;
import static dev.harsh.illuminati.spike.Theme.GOLD;
import static dev.harsh.illuminati.spike.Theme.GOLD_DIM;
import static dev.harsh.illuminati.spike.Theme.GREEN;
import static dev.harsh.illuminati.spike.Theme.GREEN_DIM;
import static dev.harsh.illuminati.spike.Theme.HAIR;
import static dev.harsh.illuminati.spike.Theme.LINE;
import static dev.harsh.illuminati.spike.Theme.MUTED;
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

    private enum Screen { PROJECTS, PROJECT, CHAT }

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
    private ScrollView msgScroll;
    private TextView sendBtn, modePill;
    private EditText input;
    private boolean focusInput;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.init(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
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

    @Override protected void onResume() { super.onResume(); council.listen(this); show(false); }
    @Override protected void onPause() { super.onPause(); council.unlisten(this); stopPulses(); }

    @Override
    public void onBackPressed() {
        if (screen == Screen.CHAT) go(Screen.PROJECT);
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
        msgList = null;
        View v;
        switch (screen) {
            case PROJECT: v = projectScreen(); break;
            case CHAT: v = chatScreen(); break;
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
        LinearLayout page = column();
        page.setPadding(dp(20), dp(18), dp(20), dp(28));

        LinearLayout brand = row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        brand.addView(logo, new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView name = sans("Illuminati", 17, TEXT, Theme.sansBold());
        name.setPadding(dp(10), 0, 0, 0);
        brand.addView(name, weight());
        brand.addView(iconButton("\u2699", v -> startActivity(new Intent(this, MainActivity.class))));
        page.addView(brand);

        page.addView(gap(sans(greeting(), 32, TEXT, Theme.serif()), 28, 4));
        page.addView(gap(sans("What should the council think about?", 15, MUTED, Theme.sans()), 0, 18));

        List<String> on = council.enabledModels();
        if (on.isEmpty()) {
            LinearLayout c = card(20);
            c.addView(sans("Set up your council", 17, TEXT, Theme.sansBold()));
            c.addView(gap(sans("Install the models, sign in, and pass the safety tests. It takes about 15 minutes, once.",
                    14, SOFT, Theme.sans()), 6, 14));
            c.addView(pill("Open Settings", true, v -> startActivity(new Intent(this, MainActivity.class))));
            page.addView(c);
        } else {
            LinearLayout ask = row();
            ask.setPadding(dp(18), dp(14), dp(10), dp(14));
            ask.setBackground(Theme.rounded(this, SURFACE, LINE, 26));
            ask.addView(sans("Ask the council\u2026", 16, MUTED, Theme.sans()), weight());
            ask.addView(sendCircle(), new LinearLayout.LayoutParams(dp(36), dp(36)));
            ask.setOnClickListener(v -> {
                projectId = store.projects().get(0).optString("id");
                chatId = store.newChat(projectId).optString("id");
                focusInput = true;
                go(Screen.CHAT);
            });
            page.addView(ask);

            String arch = architect(on);
            List<String> order = councilOrder(on);
            LinearLayout cc = card(20);
            LinearLayout r = row();
            r.addView(avatarStack(order, 34));
            LinearLayout txt = column();
            txt.setPadding(dp(12), 0, dp(8), 0);
            txt.addView(sans(nice(arch) + " designs", 15, TEXT, Theme.sansMedium()));
            StringBuilder crit = new StringBuilder();
            for (int i = 1; i < order.size(); i++)
                crit.append(i == 1 ? "" : i == order.size() - 1 ? " and " : ", ").append(nice(order.get(i)));
            txt.addView(gap(sans(crit.length() == 0 ? "No critics yet" : crit + " review", 13, MUTED, Theme.sans()), 2, 0));
            r.addView(txt, weight());
            TextView change = sans("Change", 14, GOLD, Theme.sansMedium());
            change.setPadding(dp(10), dp(8), dp(4), dp(8));
            change.setOnClickListener(v -> pickArchitect(on));
            r.addView(change);
            cc.addView(r);
            page.addView(gap(cc, 12, 0));
        }

        LinearLayout head = row();
        head.setPadding(dp(4), dp(26), dp(4), dp(10));
        head.addView(label("PROJECTS"), weight());
        TextView add = sans("+  New", 14, GOLD, Theme.sansMedium());
        add.setOnClickListener(v -> editProject(null));
        head.addView(add);
        page.addView(head);

        LinearLayout list = card(20);
        list.setPadding(0, dp(4), 0, dp(4));
        List<JSONObject> ps = store.projects();
        for (int i = 0; i < ps.size(); i++) {
            JSONObject p = ps.get(i);
            if (i > 0) list.addView(divider(72));
            String id = p.optString("id");
            int n = p.optJSONArray("chats").length();
            View rowV = listRow(tile(p.optString("name")), p.optString("name"),
                    n + (n == 1 ? " chat" : " chats") + "  \u00B7  " + ago(p.optLong("updated")), false);
            rowV.setOnClickListener(v -> { projectId = id; go(Screen.PROJECT); });
            rowV.setOnLongClickListener(v -> { confirm("Delete \u201C" + p.optString("name") + "\u201D?",
                    "Its chats are deleted too.", () -> { store.deleteProject(id); show(false); }); return true; });
            list.addView(rowV);
        }
        page.addView(list);
        return scroll(page);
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
        page.setPadding(dp(20), dp(14), dp(20), dp(28));
        LinearLayout bar = row();
        bar.addView(iconButton("\u2039", v -> go(Screen.PROJECTS)));
        bar.addView(spacer(), spacerParams());
        TextView edit = sans("Edit", 15, MUTED, Theme.sansMedium());
        edit.setPadding(dp(10), dp(8), dp(4), dp(8));
        edit.setOnClickListener(v -> editProject(p));
        bar.addView(edit);
        page.addView(bar);

        LinearLayout head = row();
        head.setPadding(0, dp(18), 0, 0);
        head.addView(tile(p.optString("name")));
        TextView title = sans(p.optString("name"), 28, TEXT, Theme.serif());
        title.setPadding(dp(14), 0, 0, 0);
        head.addView(title, weight());
        page.addView(head);

        String instr = p.optString("instructions").trim();
        LinearLayout quote = row();
        quote.setPadding(0, dp(16), 0, dp(4));
        View rule = new View(this);
        rule.setBackgroundColor(instr.isEmpty() ? LINE : GOLD);
        quote.addView(rule, new LinearLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT));
        TextView it = instr.isEmpty() ? sans("Add instructions so the council knows what this project is about", 14, GOLD, Theme.sans())
                : sans(clip(instr, 220), 15, SOFT, Theme.serifItalic());
        it.setPadding(dp(12), dp(2), 0, dp(2));
        it.setLineSpacing(0, 1.2f);
        quote.addView(it, weight());
        quote.setOnClickListener(v -> editProject(p));
        page.addView(quote);

        page.addView(gap(pill("+   New chat", true, v -> {
            chatId = store.newChat(projectId).optString("id");
            focusInput = true;
            go(Screen.CHAT);
        }), 20, 0));

        List<JSONObject> chats = store.chats(projectId);
        if (!chats.isEmpty()) {
            page.addView(gap(label("CHATS"), 26, 10));
            LinearLayout list = card(20);
            list.setPadding(0, dp(4), 0, dp(4));
            for (int i = 0; i < chats.size(); i++) {
                JSONObject c = chats.get(i);
                String id = c.optString("id");
                if (i > 0) list.addView(divider(16));
                boolean live = council.isRunning(id);
                String st = live ? "Debating now" : lastState(id);
                View r = listRow(null, c.optString("title"),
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
        bar.setPadding(dp(16), dp(12), dp(16), dp(10));
        bar.addView(iconButton("\u2039", v -> go(Screen.PROJECT)));
        TextView title = sans(c.optString("title"), 16, TEXT, Theme.sansMedium());
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(12), 0, dp(10), 0);
        bar.addView(title, weight());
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
        root.addView(msgScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout dock = column();
        dock.setPadding(dp(12), dp(4), dp(12), dp(12));
        LinearLayout box = column();
        box.setPadding(dp(16), dp(10), dp(8), dp(8));
        box.setBackground(Theme.rounded(this, SURFACE, LINE, 26));
        box.setElevation(dp(6));
        input = new EditText(this);
        input.setHint("Ask the council\u2026");
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(16);
        input.setTypeface(Theme.sans());
        input.setBackground(null);
        input.setPadding(0, dp(4), 0, dp(4));
        input.setMaxLines(7);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        box.addView(input);
        LinearLayout tools = row();
        tools.setPadding(0, dp(6), 0, 0);
        modePill = sans("", 13, SOFT, Theme.sansMedium());
        modePill.setPadding(dp(12), dp(7), dp(12), dp(7));
        modePill.setBackground(Theme.rounded(this, SURFACE2, 0, 16));
        modePill.setOnClickListener(v -> pickMode());
        updateModePill();
        tools.addView(modePill);
        tools.addView(spacer(), spacerParams());
        sendBtn = sendCircle();
        sendBtn.setOnClickListener(v -> { if (council.isRunning(chatId)) council.stop(chatId); else send(); });
        tools.addView(sendBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));
        box.addView(tools);
        dock.addView(box);
        root.addView(dock);

        renderMessages(false);
        msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
        if (focusInput) {
            focusInput = false;
            input.requestFocus();
            input.postDelayed(() -> ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                    .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT), 250);
        }
        return root;
    }

    private void updateModePill() {
        String m = store.setting("mode", "standard");
        modePill.setText((m.equals("quick") ? "Quick" : m.equals("deep") ? "Deep" : "Standard") + "  \u25BE");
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
        if (t.isEmpty() || council.isRunning(chatId)) return;
        if (council.enabledModels().isEmpty()) { toast("No model has passed the safety tests yet. Open Settings."); return; }
        input.setText("");
        hideKeyboard();
        council.ask(chatId, t, store.setting("mode", "standard"));
        renderMessages(true);
    }

    private void renderMessages(boolean scrollDown) {
        if (msgList == null) return;
        stopPulses();
        boolean busy = council.isRunning(chatId);
        sendBtn.setText(busy ? "\u25A0" : "\u2191");
        sendBtn.setTextSize(busy ? 14 : 19);
        sendBtn.setTextColor(busy ? RED : BG);
        ((GradientDrawable) sendBtn.getBackground()).setColor(busy ? RED_DIM : GOLD);
        msgList.removeAllViews();
        List<JSONObject> msgs = store.messages(chatId);
        if (msgs.isEmpty()) { msgList.addView(emptyState()); return; }
        List<List<JSONObject>> turns = new ArrayList<>();
        for (JSONObject m : msgs) {
            if ("user".equals(m.optString("role")) || turns.isEmpty()) turns.add(new ArrayList<>());
            turns.get(turns.size() - 1).add(m);
        }
        for (int t = 0; t < turns.size(); t++) renderTurn(t, turns.get(t), busy && t == turns.size() - 1);
        if (scrollDown) msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
    }

    private View emptyState() {
        LinearLayout e = column();
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(dp(8), dp(48), dp(8), 0);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        e.addView(logo, new LinearLayout.LayoutParams(dp(56), dp(56)));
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
            chip.setPadding(dp(16), dp(12), dp(16), dp(12));
            chip.setBackground(Theme.rounded(this, BG, LINE, 16));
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
            if ("user".equals(r)) msgList.addView(userBubble(m.optString("text")));
            else if ("final".equals(r)) fin = m;
            else debate.add(m);
        }
        String key = chatId + ":" + index;
        boolean open = !collapsedTurns.contains(key);

        if (live) {
            LinearLayout tl = column();
            tl.setPadding(0, dp(18), 0, 0);
            for (JSONObject m : debate) tl.addView(timelineItem(m, false));
            tl.addView(thinkingRow());
            msgList.addView(tl);
            return;
        }
        // Chronological, like a group chat: every model's turn, then the council's final answer.
        if (open && !debate.isEmpty()) {
            LinearLayout tl = column();
            tl.setPadding(0, dp(18), 0, 0);
            for (int i = 0; i < debate.size(); i++) tl.addView(timelineItem(debate.get(i), i == debate.size() - 1 && fin == null));
            msgList.addView(tl);
        }
        if (fin != null) msgList.addView(answerBlock(fin, debate, key, open));
    }

    private View userBubble(String s) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(Gravity.END);
        wrap.setPadding(dp(56), dp(22), 0, 0);
        TextView t = sans(s, 15.5f, TEXT, Theme.sans());
        t.setTextIsSelectable(true);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(dp(16), dp(11), dp(16), dp(11));
        GradientDrawable g = new GradientDrawable();
        g.setColor(SURFACE2);
        float r = dp(20);
        g.setCornerRadii(new float[]{r, r, r, r, dp(6), dp(6), r, r});
        t.setBackground(g);
        wrap.addView(t);
        return wrap;
    }

    private View answerBlock(JSONObject f, List<JSONObject> debate, String key, boolean open) {
        String state = f.optString("state");
        String answer = f.optString("final");
        LinearLayout b = column();
        b.setPadding(0, dp(18), 0, 0);

        LinearLayout head = row();
        List<String> who = new ArrayList<>();
        for (JSONObject m : debate) if (m.has("agent") && !who.contains(m.optString("agent"))) who.add(m.optString("agent"));
        if (!who.isEmpty()) head.addView(avatarStack(who, 24));
        TextView lab = sans("Council", 14, SOFT, Theme.sansMedium());
        lab.setPadding(dp(who.isEmpty() ? 0 : 10), 0, dp(10), 0);
        head.addView(lab);
        head.addView(stateChip(state, debate));
        b.addView(head);

        String summary = f.optString("summary");
        if (!summary.isEmpty() && (answer.isEmpty() || !"CONVERGED".equals(state))) {
            TextView s = sans(summary, 13.5f, answer.isEmpty() ? RED : MUTED, Theme.sans());
            s.setLineSpacing(0, 1.2f);
            b.addView(gap(s, 10, 0));
        }
        if (!answer.isEmpty()) {
            TextView body = sans("", 17, TEXT, Theme.serif());
            body.setText(md(answer));
            body.setTextIsSelectable(true);
            body.setLineSpacing(dp(3), 1.18f);
            b.addView(gap(body, 12, 0));
        }
        LinearLayout actions = row();
        actions.setPadding(0, dp(14), 0, 0);
        if (!answer.isEmpty()) {
            actions.addView(smallPill("Copy", v -> {
                ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("answer", answer));
                toast("Copied");
            }));
        }
        if (!debate.isEmpty()) {
            actions.addView(smallPill((open ? "Hide the debate" : "Show the debate") + "  \u00B7  " + debate.size(),
                    v -> { if (!collapsedTurns.remove(key)) collapsedTurns.add(key); renderMessages(false); }));
        }
        b.addView(actions);
        return b;
    }

    private View stateChip(String state, List<JSONObject> debate) {
        int rounds = 0;
        for (JSONObject m : debate) if ("review".equals(m.optString("kind"))) rounds = Math.max(rounds, m.optInt("version"));
        String text;
        int fg, bg;
        switch (state) {
            case "CONVERGED":
                text = "\u2713 Agreed" + (rounds > 1 ? " after " + rounds + " rounds" : "");
                fg = GREEN; bg = GREEN_DIM; break;
            case "ROUND_LIMIT_REACHED": text = "Round limit \u00B7 open issues"; fg = ORANGE; bg = ORANGE_DIM; break;
            case "PARTIAL_REVIEW": text = "Partly reviewed"; fg = ORANGE; bg = ORANGE_DIM; break;
            case "PAUSED_AUTH": text = "Needs sign-in"; fg = RED; bg = RED_DIM; break;
            case "PAUSED_QUOTA": text = "Plan limit hit"; fg = RED; bg = RED_DIM; break;
            case "CANCELLED": text = "Stopped"; fg = MUTED; bg = SURFACE2; break;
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
            default: return "";
        }
    }

    /** One step of the debate: avatar with a connecting line, who did what, and the content. */
    private View timelineItem(JSONObject m, boolean last) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout rail = column();
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        String role = m.optString("role");
        String agent = m.optString("agent");
        if ("note".equals(role)) {
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(LINE);
            dot.setBackground(g);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(8), dp(8));
            dl.topMargin = dp(6);
            rail.addView(dot, dl);
        } else {
            rail.addView(Theme.avatar(this, m.optString("name"), color(agent), 28), new LinearLayout.LayoutParams(dp(28), dp(28)));
        }
        View line = new View(this);
        line.setBackgroundColor(last ? 0 : LINE);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(dp(2), 0, 1);
        ll.topMargin = dp(4);
        rail.addView(line, ll);
        r.addView(rail, new LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout body = column();
        body.setPadding(dp(12), 0, 0, dp(18));
        if ("note".equals(role)) {
            body.addView(sans(m.optString("text"), 13, MUTED, Theme.sans()));
        } else {
            String kind = m.optString("kind");
            String secs = m.has("seconds") ? "  \u00B7  " + Math.round(m.optDouble("seconds")) + " s" : "";
            String what = "review".equals(kind) ? "reviewed v" + m.optInt("version")
                    : "draft".equals(kind) ? "drafted v1" : "revised to v" + m.optInt("version");
            SpannableStringBuilder hd = new SpannableStringBuilder(m.optString("name"));
            hd.setSpan(new FontSpan(Theme.sansBold()), 0, hd.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int s0 = hd.length();
            hd.append("  ").append(what).append(secs);
            hd.setSpan(new ForegroundColorSpan(MUTED), s0, hd.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            TextView h = sans("", 14, TEXT, Theme.sans());
            h.setText(hd);
            h.setPadding(0, dp(4), 0, 0);
            body.addView(h);
            if ("review".equals(kind)) addReview(body, m);
            else addDraft(body, m.optString("text"));
        }
        r.addView(body, weight());
        return r;
    }

    private void addReview(LinearLayout body, JSONObject m) {
        boolean ok = "approved".equals(m.optString("verdict"));
        JSONArray issues = m.optJSONArray("issues");
        int n = issues == null ? 0 : issues.length();
        TextView v = sans(ok ? "\u2713  Approved" + (n > 0 ? " \u00B7 " + n + " minor note" + (n == 1 ? "" : "s") : "")
                : "Changes requested \u00B7 " + n + (n == 1 ? " issue" : " issues"), 13, ok ? GREEN : ORANGE, Theme.sansMedium());
        body.addView(gap(v, 6, 2));
        for (int i = 0; i < n; i++) {
            JSONObject is = issues.optJSONObject(i);
            String sev = is.optString("severity");
            LinearLayout r = row();
            r.setGravity(Gravity.TOP);
            r.setPadding(0, dp(8), 0, 0);
            int fg = "P1".equals(sev) ? RED : "P2".equals(sev) ? ORANGE : MUTED;
            int bg = "P1".equals(sev) ? RED_DIM : "P2".equals(sev) ? ORANGE_DIM : SURFACE2;
            TextView badge = sans(sev, 11, fg, Theme.sansBold());
            badge.setPadding(dp(7), dp(2), dp(7), dp(2));
            badge.setBackground(Theme.rounded(this, bg, 0, 8));
            r.addView(badge);
            LinearLayout col = column();
            col.setPadding(dp(10), 0, 0, 0);
            TextView prob = sans(is.optString("problem"), 14, SOFT, Theme.sans());
            prob.setLineSpacing(0, 1.15f);
            prob.setTextIsSelectable(true);
            col.addView(prob);
            if (!is.optString("fix").isEmpty()) {
                TextView fix = sans("Fix: " + is.optString("fix"), 13, MUTED, Theme.sans());
                fix.setLineSpacing(0, 1.15f);
                col.addView(gap(fix, 3, 0));
            }
            r.addView(col, weight());
            body.addView(r);
        }
    }

    private void addDraft(LinearLayout body, String text) {
        LinearLayout box = column();
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.setBackground(Theme.rounded(this, BG, HAIR, 14));
        TextView t = sans("", 15, SOFT, Theme.serif());
        t.setText(md(text));
        t.setLineSpacing(dp(2), 1.12f);
        t.setMaxLines(5);
        t.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(t);
        TextView more = sans("Show all", 13, GOLD, Theme.sansMedium());
        more.setPadding(0, dp(8), 0, 0);
        more.setOnClickListener(v -> {
            boolean full = t.getMaxLines() == Integer.MAX_VALUE;
            t.setMaxLines(full ? 5 : Integer.MAX_VALUE);
            t.setTextIsSelectable(!full);
            more.setText(full ? "Show all" : "Show less");
        });
        box.addView(more);
        body.addView(gap(box, 8, 0));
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

    // ================= Markdown (headings, lists, bold, code) =================

    private static final Pattern BOLD = Pattern.compile("\\*\\*(.+?)\\*\\*");
    private static final Pattern CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern BULLET = Pattern.compile("^(\\s*)[-*\u2022] (.*)");
    private static final Pattern NUMBER = Pattern.compile("^(\\s*)(\\d+[.)]) (.*)");

    private CharSequence md(String src) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] lines = src.replace("\r", "").split("\n", -1);
        boolean fence = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.trim().startsWith("```")) { fence = !fence; continue; }
            if (line.trim().matches("^(-{3,}|\\*{3,}|_{3,})$")) continue;
            int start = out.length();
            if (fence) {
                out.append(line.isEmpty() ? " " : line);
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(0.82f), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new BackgroundColorSpan(RAISED), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(SOFT), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                int h = 0;
                while (h < line.length() && h < 6 && line.charAt(h) == '#') h++;
                Matcher bm = BULLET.matcher(line), nm = NUMBER.matcher(line);
                if (h > 0 && h < line.length() && line.charAt(h) == ' ') {
                    inline(out, line.substring(h + 1));
                    out.setSpan(new FontSpan(Theme.serifBold()), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new RelativeSizeSpan(h == 1 ? 1.32f : h == 2 ? 1.18f : 1.06f), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if (bm.matches()) {
                    int indent = dp(6) + bm.group(1).length() * dp(8);
                    out.append("\u2022  ");
                    out.setSpan(new ForegroundColorSpan(GOLD), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    inline(out, bm.group(2));
                    out.setSpan(new LeadingMarginSpan.Standard(indent, indent + dp(14)), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if (nm.matches()) {
                    int indent = dp(4) + nm.group(1).length() * dp(8);
                    out.append(nm.group(2)).append("  ");
                    out.setSpan(new ForegroundColorSpan(GOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    inline(out, nm.group(3));
                    out.setSpan(new LeadingMarginSpan.Standard(indent, indent + dp(20)), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else {
                    inline(out, line);
                }
            }
            if (i < lines.length - 1) out.append('\n');
        }
        return out;
    }

    private void inline(SpannableStringBuilder out, String s) {
        int pos = 0;
        Matcher m = CODE.matcher(s);
        while (m.find()) {
            bold(out, s.substring(pos, m.start()));
            int st = out.length();
            out.append(m.group(1));
            out.setSpan(new TypefaceSpan("monospace"), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new RelativeSizeSpan(0.88f), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new BackgroundColorSpan(RAISED), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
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
            out.setSpan(new FontSpan(Theme.serifBold()), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new ForegroundColorSpan(TEXT), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            pos = m.end();
        }
        out.append(s.substring(pos));
    }

    /** Sets a Typeface object (TypefaceSpan(Typeface) needs API 28; minSdk is 26). */
    private static final class FontSpan extends MetricAffectingSpan {
        private final Typeface tf;
        FontSpan(Typeface tf) { this.tf = tf; }
        @Override public void updateDrawState(TextPaint p) { apply(p); }
        @Override public void updateMeasureState(TextPaint p) { apply(p); }
        private void apply(Paint p) { if (tf != null) p.setTypeface(tf); }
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

    private View tile(String name) {
        TextView t = sans(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(), 20, GOLD, Theme.serifBold());
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setBackground(Theme.rounded(this, GOLD_DIM, 0, 12));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        return t;
    }

    private View listRow(View lead, String title, String sub, boolean live) {
        LinearLayout r = row();
        r.setPadding(dp(16), dp(13), dp(16), dp(13));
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
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(GOLD);
            dot.setBackground(g);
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
        TextView s = sans(sub, 13, live ? GOLD : MUTED, Theme.sans());
        s.setSingleLine(true);
        subRow.addView(s);
        c.addView(subRow);
        r.addView(c, weight());
        r.addView(sans("\u203A", 20, MUTED, Theme.sans()));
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

    private TextView iconButton(String glyph, View.OnClickListener l) {
        boolean back = glyph.equals("\u2039");
        TextView t = sans(glyph, back ? 24 : 18, SOFT, Theme.sans());
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setPadding(0, 0, 0, back ? dp(3) : 0);
        t.setBackground(Theme.rounded(this, SURFACE, 0, 18));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        t.setOnClickListener(l);
        return t;
    }

    private TextView sendCircle() {
        TextView s = sans("\u2191", 19, BG, Theme.sansBold());
        s.setGravity(Gravity.CENTER);
        s.setIncludeFontPadding(false);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(GOLD);
        s.setBackground(g);
        return s;
    }

    private TextView pill(String text, boolean primary, View.OnClickListener l) {
        TextView b = sans(text, 16, primary ? BG : GOLD, Theme.sansBold());
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(14), dp(18), dp(14));
        b.setBackground(Theme.rounded(this, primary ? GOLD : SURFACE, primary ? 0 : LINE, 26));
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private TextView smallPill(String text, View.OnClickListener l) {
        TextView b = sans(text, 13, SOFT, Theme.sansMedium());
        b.setPadding(dp(12), dp(7), dp(12), dp(7));
        b.setBackground(Theme.rounded(this, BG, LINE, 16));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView label(String s) {
        TextView t = sans(s, 12, MUTED, Theme.sansMedium());
        t.setLetterSpacing(0.1f);
        return t;
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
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
        c.setBackground(Theme.rounded(this, SURFACE, HAIR, radius));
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

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
