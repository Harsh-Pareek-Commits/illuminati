package dev.harsh.illuminati.spike;

import static dev.harsh.illuminati.spike.Theme.BG;
import static dev.harsh.illuminati.spike.Theme.GOLD;
import static dev.harsh.illuminati.spike.Theme.GREEN;
import static dev.harsh.illuminati.spike.Theme.HAIR;
import static dev.harsh.illuminati.spike.Theme.MUTED;
import static dev.harsh.illuminati.spike.Theme.RED;
import static dev.harsh.illuminati.spike.Theme.SURFACE;
import static dev.harsh.illuminati.spike.Theme.TEXT;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Runtime spike: proves a self-contained APK can host Node, Python and the three CLIs.
 * Logic: setup steps and checks are built from the model registry; the UI only shows their state.
 */
public class MainActivity extends Activity {

    /** Base setup shared by every model: {label, command}. A null command means "unpack the base". */
    private static final String[][] BASE_STEPS = {
            {"Unpack Debian base", null},
            {"System packages", "apt-get update -q && DEBIAN_FRONTEND=noninteractive apt-get install -y -q "
                    + "--no-install-recommends ca-certificates curl git python3 python3-venv procps xz-utils"},
            {"Node.js 22", "node -v 2>/dev/null | grep -q '^v22' || "
                    + "(curl -fsSL https://deb.nodesource.com/setup_22.x | bash - && "
                    + "DEBIAN_FRONTEND=noninteractive apt-get install -y -q nodejs)"},
    };

    /** Built from the model registry at start: no model is named in this file. */
    private String[][] steps, checks;
    private List<Models.Model> models = new ArrayList<>();

    // Palette: read from Theme each time (the palette is chosen in Appearance, below).

    private Runtime runtime;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Deque<String> logLines = new ArrayDeque<>();
    private volatile boolean busy;
    private volatile boolean redrawPending;

    private TextView status, footer, log, batteryState;
    private ProgressBar progress;
    private ScrollView logScroll;
    private TextView[] stepRows, checkRows, signRows;

    // Sign-in session (one at a time)
    private volatile Process signProc;
    private ScrollView pageScroll;
    private TextView signNote;  // what to know before signing in (registry "sign_in_note"), e.g. a paid plan is needed
    private volatile OutputStream signInput;
    private LinearLayout signPanel;
    private TextView signStatus, signCode, signTail;
    private TextView openLink, copyCode, submitCode;
    private EditText codeInput;
    private volatile String signUrl = "";
    private volatile boolean signFinished;
    private final Deque<String> signRaw = new ArrayDeque<>();

    // ---------- layout ----------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Theme.init(this);
        runtime = new Runtime(this);
        buildPlan();
        Theme.window(this);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        page.setPadding(dp(20), dp(14), dp(20), dp(28));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.FrameLayout back = new android.widget.FrameLayout(this);
        back.setBackground(Theme.rounded(this, SURFACE, HAIR, 20));
        back.addView(Theme.icon(this, Icons.Kind.BACK, Theme.SOFT),
                new android.widget.FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        back.setContentDescription("Back");
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        page.addView(top);

        TextView title = text("Settings", 30, TEXT, false);
        title.setTypeface(Theme.serif());
        title.setPadding(0, dp(22), 0, 0);
        page.addView(title);
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        TextView sub = text("Illuminati  \u00B7  v" + ver, 14, MUTED, false);
        sub.setPadding(0, dp(4), 0, dp(20));
        page.addView(sub);

        page.addView(buildAppearanceCard());
        page.addView(sectionLabel("RUNTIME"));

        status = text("", 15, TEXT, false);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        LinearLayout statusCard = card();
        statusCard.addView(status);
        statusCard.addView(progress);
        page.addView(statusCard);

        LinearLayout bg = card();
        bg.addView(text("Run in the background", 16, TEXT, true));
        batteryState = text("", 14, MUTED, false);
        bg.addView(batteryState);
        bg.addView(button("Allow", false, v -> askBatteryExemption()));
        page.addView(bg);

        LinearLayout setup = card();
        setup.addView(text("Setup", 16, TEXT, true));
        stepRows = rows(setup, steps);
        setup.addView(button("Set up runtime", true, v -> startSetup()));
        page.addView(setup);

        page.addView(sectionLabel("MODELS"));
        page.addView(buildModelsCard());
        page.addView(buildRolesCard());
        page.addView(buildConnectorsCard());
        page.addView(buildSignInCard());
        page.addView(buildSafetyCard());
        page.addView(sectionLabel("TOOLS"));

        LinearLayout checksCard = card();
        checksCard.addView(text("Checks", 16, TEXT, true));
        checkRows = rows(checksCard, checks);
        checksCard.addView(button("Run checks", false, v -> startChecks()));
        footer = text("", 13, MUTED, false);
        checksCard.addView(footer);
        page.addView(checksCard);

        LinearLayout tools = card();
        tools.addView(text("Diagnostics", 16, TEXT, true));
        EditText cmd = new EditText(this);
        cmd.setHint("Command, e.g. claude --help");
        cmd.setHintTextColor(MUTED);
        cmd.setTextColor(TEXT);
        cmd.setSingleLine(true);
        cmd.setTypeface(Typeface.MONOSPACE);
        cmd.setBackground(rounded(BG, HAIR, 10));
        cmd.setPadding(dp(12), dp(10), dp(12), dp(10));
        tools.addView(cmd);
        tools.addView(button("Run", false, v -> runOne(cmd.getText().toString())));
        TextView toggle = text("Show log \u25BE", 14, GOLD, false);
        toggle.setPadding(0, dp(12), 0, dp(4));
        tools.addView(toggle);
        log = text("", 11, MUTED, false);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
        logScroll = new ScrollView(this);
        logScroll.addView(log);
        logScroll.setVisibility(View.GONE);
        tools.addView(logScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(320)));
        toggle.setOnClickListener(v -> {
            boolean show = logScroll.getVisibility() != View.VISIBLE;
            logScroll.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText(show ? "Hide log \u25B4" : "Show log \u25BE");
        });
        page.addView(tools);

        ScrollView scroll = new ScrollView(this);
        pageScroll = scroll;
        scroll.setBackgroundColor(BG);
        scroll.addView(page);
        setContentView(scroll);

        status.setText(runtime.isExtracted()
                ? "Runtime installed. Run checks to confirm."
                : "Not set up yet. Allow background running, then tap Set up runtime.");
        new Thread(() -> {
            try { runtime.refresh(); } catch (Exception e) { appendLog("refresh failed: " + e); }
            refreshSignIns();
            loadSafetyResults();
        }).start();
    }

    // ---------- models: plug and play ----------

    /**
     * Every model in the registry, built-in or yours: whether it's in the council, its safety status, and
     * Add / Edit / Remove. A new or edited model joins the council only after it passes the safety tests.
     */
    private LinearLayout buildModelsCard() {
        LinearLayout c = card();
        c.addView(text("Council models", 16, TEXT, true));
        TextView note = text("Add any CLI model that works with your subscription. A model joins the council only after it "
                + "signs in and passes the safety tests below; editing how it runs means testing it again.", 13, MUTED, false);
        note.setPadding(0, dp(4), 0, dp(4));
        c.addView(note);
        TextView free = text("Free: Antigravity works with a free Google account. Gemini API, OpenRouter and Groq each take a "
                + "free key (no card) and stay away from your repo code unless you allow it. Claude has no free plan "
                + "that works here, and Codex in the terminal may need a paid ChatGPT plan.", 12, Theme.SOFT, false);
        free.setPadding(dp(12), dp(10), dp(12), dp(10));
        free.setBackground(rounded(Theme.SURFACE2, HAIR, 12));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.setMargins(0, dp(6), 0, dp(2));
        c.addView(free, flp);
        Council council = Council.get(this);
        JSONObject caps = council.caps();
        java.util.Set<String> built;
        try { built = Models.builtInIds(this); } catch (Exception e) { built = new java.util.HashSet<>(); }
        for (Models.Model m : models) {
            if ("tool".equals(m.kind)) continue;
            JSONObject t = caps.optJSONObject(m.id);
            boolean passed = Council.tested(m, t);
            boolean changed = t != null && t.optBoolean("enabled") && !passed;
            String status = passed ? ("Passed the safety tests" + (t != null && t.optBoolean("makes_images") ? "  \u00B7  makes pictures" : "")) : changed || (t != null && t.has("note")) ? "Changed: run the safety tests again"
                    : t != null ? "Didn't pass the safety tests yet" : "Needs sign-in and safety tests";
            if (m.user) status += built.contains(m.id) ? "  \u00B7  edited by you" : "  \u00B7  added by you";
            if (m.raw != null && m.raw.optBoolean("shares_prompts"))
                status += m.raw.optBoolean("code_ok") ? "  \u00B7  free key, sees code" : "  \u00B7  free key, no code";

            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(12), 0, dp(4));
            int col = Theme.modelColor(m, m.id);
            TextView av = Theme.avatar(this, m.name, col, 34);
            r.addView(av, new LinearLayout.LayoutParams(dp(34), dp(34)));
            LinearLayout words = new LinearLayout(this);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setPadding(dp(12), 0, dp(8), 0);
            words.addView(text(m.name, 15, TEXT, true));
            TextView st = text(status, 12, passed ? GREEN : MUTED, false);
            st.setPadding(0, dp(2), 0, 0);
            words.addView(st);
            r.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            android.widget.Switch sw = new android.widget.Switch(this);
            sw.setChecked(m.council);
            sw.setContentDescription("In the council");
            sw.setThumbTintList(android.content.res.ColorStateList.valueOf(m.council ? GOLD : MUTED));
            sw.setOnCheckedChangeListener((b, on) -> {
                try { Models.setCouncil(this, m.id, on); } catch (Exception e) { toast("Couldn't save: " + e.getMessage()); return; }
                m.council = on;
                sw.setThumbTintList(android.content.res.ColorStateList.valueOf(on ? GOLD : MUTED));
                council.registryChanged();
                toast(on ? m.name + " is in the council" : m.name + " sits out: no debates, no @mentions");
            });
            r.addView(sw);
            r.setOnClickListener(v -> modelActions(m));
            c.addView(r);
        }
        TextView hint = text("Tap a model to edit or remove it. The switch keeps it in or out of the council.", 12, MUTED, false);
        hint.setPadding(0, dp(10), 0, 0);
        c.addView(hint);
        c.addView(button("Add a model", true, v -> editModel(null)));
        c.addView(button("Add a free-key model", false, v -> addFreeKeyModel()));
        TextView restore = text("Restore the built-in models", 13, MUTED, false);
        restore.setGravity(Gravity.END);
        restore.setPadding(0, dp(12), 0, dp(2));
        restore.setOnClickListener(v -> new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                .setTitle("Restore the built-in models?")
                .setMessage("Brings back built-in models you removed and undoes your edits to them. Models you added stay.")
                .setPositiveButton("Restore", (d, w) -> {
                    try {
                        for (String id : Models.builtInIds(this)) Council.get(this).forgetTests(id);
                        Models.restoreBuiltIns(this);
                    } catch (Exception e) { toast("Couldn't restore: " + e.getMessage()); return; }
                    Council.get(this).registryChanged();
                    recreate();
                }).setNegativeButton("Cancel", null).show());
        c.addView(restore);
        return c;
    }

    private void modelActions(Models.Model m) {
        boolean freeKey = m.raw != null && m.raw.optBoolean("shares_prompts");
        boolean codeOk = freeKey && m.raw.optBoolean("code_ok");
        String[] items = freeKey ? new String[]{"Edit", "Remove", codeOk ? "Keep it away from repo code" : "Let it see repo code"}
                : new String[]{"Edit", "Remove"};
        new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                .setTitle(m.name)
                .setItems(items, (d, i) -> {
                    if (i == 0) { editModel(m); return; }
                    if (i == 2) { setCodeAccess(m, !codeOk); return; }
                    new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                            .setTitle("Remove " + m.name + "?")
                            .setMessage("It leaves the council and Settings. Its install and sign-in stay on the phone. "
                                    + "Built-in models come back with Restore.")
                            .setPositiveButton("Remove", (d2, w) -> {
                                try { Models.remove(this, m.id); } catch (Exception e) { toast("Couldn't remove: " + e.getMessage()); return; }
                                Council.get(this).forgetTests(m.id);
                                Council.get(this).registryChanged();
                                recreate();
                            }).setNegativeButton("Cancel", null).show();
                }).show();
    }

    // ---------- council roles: who leads, who reviews, how each acts, rules for all ----------

    static final String[][] ROLE_IDEAS = {
            {"Skeptic", "Look for what could go wrong: risks, wrong assumptions, missing cases."},
            {"Pragmatist", "Push for the simplest thing that works; cut anything not needed now."},
            {"Security", "Check for security, privacy and safety problems first."},
            {"Cost and limits", "Watch cost, quotas, performance and battery."},
            {"Plain words", "Make the answer clear for a busy reader: short, concrete, no jargon."},
    };
    static final String[] RULE_IDEAS = {
            "Start with a one-line answer, then the details.",
            "State your assumptions and say when you're not sure.",
            "Prefer the simplest solution that works.",
            "Give concrete steps, numbers and examples.",
            "Disagree openly when you think an answer is wrong.",
            "Keep answers under 300 words unless I ask for more.",
    };

    private List<Models.Model> councilModels() {
        List<Models.Model> out = new java.util.ArrayList<>();
        for (Models.Model m : models) if (!"tool".equals(m.kind) && m.council) out.add(m);
        return out;
    }

    private String nameOf(String id) {
        for (Models.Model m : models) if (m.id.equals(id)) return m.name;
        return id;
    }

    private LinearLayout buildRolesCard() {
        Store st = Store.get(this);
        LinearLayout c = card();
        c.addView(text("Council roles", 16, TEXT, true));
        TextView note = text("Who leads, who reviews, and how each model should act. Only models in the council "
                + "and past their safety tests take part.", 13, MUTED, false);
        note.setPadding(0, dp(4), 0, dp(4));
        c.addView(note);
        List<Models.Model> on = councilModels();
        if (on.isEmpty()) {
            c.addView(text("No models are in the council yet.", 13, MUTED, false));
            return c;
        }
        String arch = st.setting("architect", "claude");
        boolean archOn = false;
        for (Models.Model m : on) if (m.id.equals(arch)) archOn = true;
        if (!archOn) arch = on.get(0).id;
        final String architect = arch;

        c.addView(roleLabel("ARCHITECT"));
        c.addView(roleRow(nameOf(architect), "Drafts the answer and revises it after the critics speak", "Change",
                v -> {
                    String[] names = new String[on.size()];
                    for (int i = 0; i < on.size(); i++) names[i] = on.get(i).name;
                    new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog).setTitle("Who leads?")
                            .setItems(names, (d, i) -> {
                                st.setSetting("architect", on.get(i).id);
                                recreate();
                            }).show();
                }));

        c.addView(roleLabel("CRITICS"));
        java.util.Set<String> picked = new java.util.LinkedHashSet<>();
        for (String x : st.setting("critics", "").split(",")) if (!x.trim().isEmpty()) picked.add(x.trim());
        TextView none = text(picked.isEmpty() ? "None picked, so every other council model reviews."
                : "Only the ticked models review.", 12, MUTED, false);
        for (Models.Model m : on) {
            if (m.id.equals(architect)) continue;
            android.widget.CheckBox cb = new android.widget.CheckBox(this);
            cb.setText(m.name + " reviews");
            cb.setTextColor(TEXT);
            cb.setChecked(picked.contains(m.id));
            cb.setOnCheckedChangeListener((b, yes) -> {
                if (yes) picked.add(m.id); else picked.remove(m.id);
                st.setSetting("critics", String.join(",", picked));
                none.setText(picked.isEmpty() ? "None picked, so every other council model reviews."
                        : "Only the ticked models review.");
            });
            c.addView(cb);
        }
        c.addView(none);

        c.addView(roleLabel("HOW EACH ONE ACTS"));
        JSONObject roles;
        try { roles = new JSONObject(st.setting("roles", "{}")); } catch (Exception e) { roles = new JSONObject(); }
        for (Models.Model m : on) {
            String role = roles.optString(m.id, "");
            String focus = m.raw == null ? "" : m.raw.optString("focus", "");
            c.addView(roleRow(m.name, role.isEmpty() ? "No role set" + (focus.isEmpty() ? "" : "  \u00B7  good at " + focus) : role,
                    "Edit", v -> editRole(m)));
        }

        c.addView(roleLabel("RULES FOR EVERY ANSWER"));
        String rules = st.setting("councilRules", "").trim();
        TextView rl = text(rules.isEmpty() ? "No rules yet. Rules go to every model in every chat." : rules, 13,
                rules.isEmpty() ? MUTED : Theme.SOFT, false);
        rl.setPadding(dp(12), dp(10), dp(12), dp(10));
        rl.setBackground(rounded(BG, HAIR, 12));
        c.addView(rl);
        c.addView(button(rules.isEmpty() ? "Add rules" : "Edit rules", false, v -> editRules()));
        return c;
    }

    private TextView roleLabel(String s) {
        TextView t = text(s, 11, MUTED, true);
        t.setLetterSpacing(0.1f);
        t.setPadding(0, dp(16), 0, dp(6));
        return t;
    }

    private LinearLayout roleRow(String title, String detail, String action, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(6), 0, dp(6));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text(title, 15, TEXT, true));
        TextView d = text(detail, 12, MUTED, false);
        d.setMaxLines(3);
        d.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.addView(d);
        r.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView a = text(action, 13, GOLD, true);
        a.setPadding(dp(12), dp(8), dp(4), dp(8));
        r.addView(a);
        r.setOnClickListener(l);
        return r;
    }

    /** Free text plus one-tap ideas; empty means the model's default focus. */
    private void editRole(Models.Model m) {
        Store st = Store.get(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(8));
        JSONObject roles;
        try { roles = new JSONObject(st.setting("roles", "{}")); } catch (Exception e) { roles = new JSONObject(); }
        final JSONObject all = roles;
        EditText f = formField(box, "How " + m.name + " should act (only it sees this)",
                "e.g. Be the skeptic: look for risks and wrong assumptions.", all.optString(m.id, ""), true);
        f.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(400)});
        TextView ideas = text("Ideas, tap one:", 12, MUTED, true);
        ideas.setPadding(0, dp(12), 0, dp(4));
        box.addView(ideas);
        for (String[] idea : ROLE_IDEAS) {
            TextView t = text(idea[0] + ": " + idea[1], 13, Theme.SOFT, false);
            t.setPadding(dp(10), dp(8), dp(10), dp(8));
            t.setBackground(rounded(Theme.SURFACE2, HAIR, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(6);
            t.setOnClickListener(v -> f.setText(idea[1]));
            box.addView(t, lp);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                .setTitle(m.name + "'s role")
                .setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    try {
                        String v = f.getText().toString().trim();
                        if (v.isEmpty()) all.remove(m.id); else all.put(m.id, v);
                        st.setSetting("roles", all.toString());
                    } catch (Exception e) { toast("Couldn't save: " + e.getMessage()); return; }
                    recreate();
                })
                .setNeutralButton("Clear", (d, w) -> {
                    all.remove(m.id);
                    st.setSetting("roles", all.toString());
                    recreate();
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Rules every model gets in every chat; ideas add a line each. */
    private void editRules() {
        Store st = Store.get(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(8));
        EditText f = formField(box, "One rule per line", "e.g. Start with a one-line answer, then the details.",
                st.setting("councilRules", ""), true);
        f.setMaxLines(10);
        f.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2000)});
        TextView ideas = text("Ideas, tap to add:", 12, MUTED, true);
        ideas.setPadding(0, dp(12), 0, dp(4));
        box.addView(ideas);
        for (String rule : RULE_IDEAS) {
            TextView t = text("+  " + rule, 13, Theme.SOFT, false);
            t.setPadding(dp(10), dp(8), dp(10), dp(8));
            t.setBackground(rounded(Theme.SURFACE2, HAIR, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(6);
            t.setOnClickListener(v -> {
                String cur = f.getText().toString().trim();
                if (cur.contains(rule)) return;
                f.setText(cur.isEmpty() ? rule : cur + "\n" + rule);
                t.setAlpha(0.4f);
            });
            box.addView(t, lp);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                .setTitle("Rules for every answer")
                .setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    st.setSetting("councilRules", f.getText().toString().trim());
                    recreate();
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Free tiers may keep prompts, so a free-key model sees repo code only after you say yes here. */
    private void setCodeAccess(Models.Model m, boolean allow) {
        Runnable save = () -> {
            try {
                JSONObject e = new JSONObject(m.raw.toString());
                e.remove("user");
                e.remove("council");
                if (allow) e.put("code_ok", true); else e.remove("code_ok");
                Models.put(this, e);  // not a run field: the safety results still hold
            } catch (Exception ex) { toast("Couldn't save: " + ex.getMessage()); return; }
            Council.get(this).registryChanged();
            toast(allow ? m.name + " can now see repo code" : m.name + " stays away from repo code");
            recreate();
        };
        if (!allow) { save.run(); return; }
        new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                .setTitle("Let " + m.name + " see repo code?")
                .setMessage("Its free tier may keep what it's sent and use it to improve the provider's products. "
                        + "Your project's code would go to " + m.name + " in code chats.")
                .setPositiveButton("Allow", (d, w) -> save.run())
                .setNegativeButton("Cancel", null).show();
    }

    /** Any OpenAI-compatible API with a free tier: name, address, model id, where to get a key. */
    private void addFreeKeyModel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(8));
        TextView why = text("For a provider with a free API tier and no card on file. Its key is saved on this phone and "
                + "never shown. It only gets text and gives text back.", 12, MUTED, false);
        box.addView(why);
        EditText name = formField(box, "Name", "e.g. Cerebras (free key)", "", false);
        EditText base = formField(box, "API address (OpenAI-compatible)", "https://api.example.com/v1", "https://", false);
        EditText model = formField(box, "Model id", "e.g. llama-4-scout", "", false);
        EditText page = formField(box, "Where to get a key (shown at sign-in)", "https://...", "", false);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                .setTitle("Add a free-key model")
                .setView(sv)
                .setPositiveButton("Save", null)
                .setNegativeButton("Cancel", null)
                .create();
        dlg.setOnShowListener(x -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            String slug = n.toLowerCase(java.util.Locale.ROOT).replaceAll("\\(.*?\\)", "")
                    .replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
            if (slug.length() > 19) slug = slug.substring(0, 19).replaceAll("-$", "");
            String id = slug.isEmpty() ? "" : slug + "-free";
            try {
                java.util.Set<String> taken = new java.util.HashSet<>();
                for (Models.Model m : models) taken.add(m.id);
                if (taken.contains(id)) { toast("A model with that name is already there."); return; }
                Models.put(this, Models.freeKeyEntry(id, n, base.getText().toString(), model.getText().toString(),
                        page.getText().toString()));
            } catch (IllegalArgumentException bad) {
                toast(bad.getMessage());
                return;
            } catch (Exception bad) {
                toast("Couldn't save: " + bad.getMessage());
                return;
            }
            Council.get(this).forgetTests(id);
            Council.get(this).registryChanged();
            dlg.dismiss();
            toast("Added. Sign in with your free key, then run the safety tests to bring it into the council.");
            recreate();
        }));
        dlg.show();
    }

    // ---------- connectors: MCP servers whose tools the app runs for the council ----------

    private LinearLayout buildConnectorsCard() {
        LinearLayout c = card();
        c.addView(text("Connectors", 16, TEXT, true));
        TextView note = text("Tools from MCP servers the council can use in chats. The app runs each tool for a "
                + "model; tools that only read run by themselves, anything else waits for your OK in the chat, "
                + "showing exactly what will run. Servers you sign in to through a browser aren't supported yet: "
                + "use ones with a token you can paste, or none.", 13, MUTED, false);
        note.setPadding(0, dp(4), 0, dp(4));
        c.addView(note);
        if (!runtime.isExtracted()) {
            c.addView(text("Set up the runtime first.", 13, MUTED, false));
            return c;
        }
        for (JSONObject k : Connectors.list(runtime)) {
            String id = k.optString("id");
            JSONArray tools = k.optJSONArray("tools");
            int n = tools == null ? 0 : tools.length(), auto = 0, ask = 0;
            for (int i = 0; i < n; i++) {
                String m = Connectors.modeOf(tools.optJSONObject(i));
                if (m.equals("auto")) auto++; else if (m.equals("ask")) ask++;
            }
            String host = android.net.Uri.parse(k.optString("url")).getHost();
            String detail = (host == null ? "" : host + "  \u00B7  ") + (n == 0 ? "no tools yet: tap to refresh"
                    : n + " tools: " + auto + " run by themselves, " + ask + " ask you, " + (n - auto - ask) + " off");
            LinearLayout r = roleRow(k.optString("name"), detail, "Manage", v -> connectorActions(k));
            android.widget.Switch sw = new android.widget.Switch(this);
            sw.setChecked(k.optBoolean("enabled", true));
            sw.setContentDescription("Use in chats");
            sw.setOnCheckedChangeListener((b, on) -> {
                try { Connectors.setEnabled(runtime, id, on); } catch (Exception e) { toast("Couldn't save: " + e.getMessage()); }
            });
            r.addView(sw);
            c.addView(r);
        }
        c.addView(button("Add a connector", false, v -> addConnector()));
        return c;
    }

    private void addConnector() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(8));
        EditText name = formField(box, "Name", "e.g. My notes", "", false);
        EditText url = formField(box, "Server address (MCP, https)", "https://example.com/mcp", "https://", false);
        EditText tok = formField(box, "Token (optional; saved on this phone only, never shown again)", "", "", false);
        tok.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                .setTitle("Add a connector").setView(sv)
                .setPositiveButton("Add", null).setNegativeButton("Cancel", null).create();
        dlg.setOnShowListener(x -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String id;
            try {
                id = Connectors.add(runtime, name.getText().toString(), url.getText().toString(), tok.getText().toString());
            } catch (IllegalArgumentException bad) { toast(bad.getMessage()); return; }
            catch (Exception bad) { toast("Couldn't save: " + bad.getMessage()); return; }
            dlg.dismiss();
            refreshConnector(id);
        }));
        dlg.show();
    }

    /** Asks the server for its tools (connectors.py list), keeping your choices. */
    private void refreshConnector(String id) {
        toast("Getting the connector's tools\u2026");
        new Thread(() -> {
            StringBuilder out = new StringBuilder();
            try {
                runtime.run("cd /opt/illuminati && python3 -m illuminati.connectors list '" + id.replaceAll("[^a-z0-9_-]", "") + "'",
                        line -> out.append(line));
                JSONObject r = new JSONObject(out.toString().trim());
                toast(r.optBoolean("ok") ? "Found " + r.optInt("tools") + " tools" : "Couldn't reach it: " + r.optString("error"));
            } catch (Exception e) {
                toast("Couldn't reach it: " + e.getMessage());
            }
            ui.post(this::recreate);
        }).start();
    }

    private void connectorActions(JSONObject k) {
        String id = k.optString("id");
        new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog).setTitle(k.optString("name"))
                .setItems(new String[]{"Choose what each tool may do", "Refresh tools", "Remove"}, (d, i) -> {
                    if (i == 0) toolModes(k);
                    else if (i == 1) refreshConnector(id);
                    else new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                                .setTitle("Remove " + k.optString("name") + "?")
                                .setMessage("Its settings and saved token are deleted from this phone.")
                                .setPositiveButton("Remove", (d2, w) -> {
                                    try { Connectors.remove(runtime, id); } catch (Exception e) { toast("Couldn't remove: " + e.getMessage()); }
                                    recreate();
                                }).setNegativeButton("Cancel", null).show();
                }).show();
    }

    private void toolModes(JSONObject k) {
        JSONArray tools = k.optJSONArray("tools");
        if (tools == null || tools.length() == 0) { toast("No tools yet. Tap Refresh tools."); return; }
        String[] rows = new String[tools.length()];
        String[] label = {"auto", "Runs by itself", "ask", "Asks you first", "off", "Off"};
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.optJSONObject(i);
            String m = Connectors.modeOf(t);
            rows[i] = t.optString("name") + "  \u00B7  " + (m.equals("auto") ? label[1] : m.equals("ask") ? label[3] : label[5])
                    + (t.optBoolean("read_only") ? "" : "  (can change things)");
        }
        new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog).setTitle("What each tool may do")
                .setItems(rows, (d, i) -> {
                    JSONObject t = tools.optJSONObject(i);
                    String desc = t.optString("description");
                    String[] opts = t.optBoolean("read_only") ? new String[]{label[1], label[3], label[5]}
                            : new String[]{label[3], label[5], label[1] + " (it can change things)"};
                    String[] modes = t.optBoolean("read_only") ? new String[]{"auto", "ask", "off"} : new String[]{"ask", "off", "auto"};
                    new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog).setTitle(t.optString("name"))
                            .setMessage(desc.length() > 300 ? desc.substring(0, 300) + "\u2026" : desc)
                            .setItems(opts, (d2, j) -> {
                                Runnable save = () -> {
                                    try { Connectors.setMode(runtime, k.optString("id"), t.optString("name"), modes[j]); }
                                    catch (Exception e) { toast("Couldn't save: " + e.getMessage()); }
                                    recreate();
                                };
                                if (modes[j].equals("auto") && !t.optBoolean("read_only")) {
                                    new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                                            .setTitle("Let " + t.optString("name") + " run without asking?")
                                            .setMessage("The server doesn't say this tool only reads. A model could use it to send, "
                                                    + "change or delete things without showing you first.")
                                            .setPositiveButton("Let it run", (d3, w) -> save.run())
                                            .setNegativeButton("Cancel", null).show();
                                } else save.run();
                            }).show();
                }).show();
    }

    /** The add / edit form. Simple fields cover most CLIs; "Full entry (JSON)" takes any registry field. */
    private void editModel(Models.Model existing) {
        JSONObject base;
        try { base = existing == null ? new JSONObject() : new JSONObject(existing.raw.toString()); } catch (Exception e) { base = new JSONObject(); }
        base.remove("user");
        base.remove("council");
        final JSONObject start = base;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(8));
        EditText name = formField(box, "Name", "e.g. Mistral Vibe", start.optString("name"), false);
        EditText id = formField(box, "Id (short, lowercase)", "e.g. mistral", start.optString("id"), false);
        if (existing != null) id.setEnabled(false);
        EditText install = formField(box, "Install command", "e.g. npm install -g vibe-cli@1.2.0", start.optString("install"), true);
        EditText run = formField(box, "Ask command (no tools, plain answer)", "e.g. vibe -p --no-tools {prompt}",
                joinWords(start.optJSONArray("command")), true);
        android.widget.CheckBox stdin = new android.widget.CheckBox(this);
        stdin.setText("Send the question on stdin (otherwise as the {prompt} argument)");
        stdin.setTextColor(Theme.SOFT);
        stdin.setChecked("stdin".equals(start.optString("prompt_via", existing == null ? "stdin" : "arg")));
        box.addView(stdin);
        EditText ver = formField(box, "Version command", "e.g. vibe --version", joinWords(start.optJSONArray("version_command")), false);
        EditText login = formField(box, "Sign-in command", "e.g. vibe login", joinWords(start.optJSONArray("login_command")), false);
        EditText check = formField(box, "Signed-in check (exit 0 = signed in)", "e.g. vibe whoami", joinWords(start.optJSONArray("login_check")), false);
        EditText logout = formField(box, "Sign-out command (optional)", "e.g. vibe logout", start.optString("logout"), false);
        EditText mentions = formField(box, "@names (comma separated)", "e.g. mistral, vibe", joinList(start.optJSONArray("mentions")), false);
        EditText account = formField(box, "Account shown on sign-in", "e.g. Mistral account", start.optString("account"), false);
        EditText color = formField(box, "Colour", "#FF7000", start.optString("color"), false);
        EditText focus = formField(box, "What it's good at (one line, used in its role)", "e.g. fast, pragmatic code review", start.optString("focus"), false);
        EditText json = formField(box, "Full entry (JSON, optional: replaces the fields above)", "{\"id\": \"...\", ...}", "", true);
        json.setTypeface(Typeface.MONOSPACE);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);

        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this, R.style.IlluminatiDialog)
                .setTitle(existing == null ? "Add a model" : "Edit " + existing.name)
                .setView(sv)
                .setPositiveButton("Save", null)
                .setNegativeButton("Cancel", null)
                .create();
        dlg.setOnShowListener(x -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            JSONObject e;
            try {
                if (!json.getText().toString().trim().isEmpty()) {
                    e = new JSONObject(json.getText().toString().trim());
                } else {
                    e = new JSONObject(start.toString());
                    String n = name.getText().toString().trim();
                    String i = id.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                    if (i.isEmpty()) i = n.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
                    e.put("id", i);
                    e.put("name", n);
                    e.put("install", install.getText().toString().trim());
                    e.put("command", Models.words(run.getText().toString().trim()));
                    e.put("prompt_via", stdin.isChecked() ? "stdin" : "arg");
                    e.put("version_command", Models.words(ver.getText().toString().trim()));
                    putWords(e, "login_command", login);
                    putWords(e, "login_check", check);
                    putText(e, "logout", logout);
                    JSONArray ms = new JSONArray();
                    for (String s : mentions.getText().toString().split(",")) if (!s.trim().isEmpty()) ms.put(s.trim().replaceFirst("^@", "").toLowerCase(java.util.Locale.ROOT));
                    e.put("mentions", ms);
                    putText(e, "account", account);
                    putText(e, "color", color);
                    putText(e, "focus", focus);
                    if (!e.has("cost")) e.put("cost", "subscription");
                }
                if (existing != null) e.put("id", existing.id);  // editing never renames (results are keyed by id)
                e.remove("user");
                e.remove("council");
                e.remove("enabled");
                e.remove("capabilities");
                Models.put(this, e);
            } catch (IllegalArgumentException bad) {
                toast(bad.getMessage());
                return;
            } catch (Exception bad) {
                toast("Couldn't save: " + bad.getMessage());
                return;
            }
            if (existing == null || !sameRun(start, e)) Council.get(this).forgetTests(e.optString("id"));
            Council.get(this).registryChanged();
            dlg.dismiss();
            toast(existing == null ? "Added. Run setup, sign in, then the safety tests to bring it into the council."
                    : sameRun(start, e) ? "Saved." : "Saved. Run the safety tests again before it rejoins the council.");
            recreate();
        }));
        dlg.show();
    }

    /** True when nothing changed in how the model is installed or run (the fields its safety tests vouch for). */
    private static boolean sameRun(JSONObject a, JSONObject b) {
        for (String k : new String[]{"command", "prompt_via", "effort_args", "install", "version", "version_command", "image_args"})
            if (!String.valueOf(a.opt(k)).equals(String.valueOf(b.opt(k)))) return false;
        return true;
    }

    private EditText formField(LinearLayout box, String label, String hint, String value, boolean multi) {
        TextView l = text(label, 12, MUTED, true);
        l.setPadding(0, dp(12), 0, dp(4));
        box.addView(l);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(Theme.blend(MUTED, BG, 0.3f));
        e.setTextColor(TEXT);
        e.setTextSize(14);
        e.setText(value == null ? "" : value);
        e.setBackground(rounded(BG, HAIR, 10));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (multi) { e.setMinLines(1); e.setMaxLines(6); } else e.setSingleLine(true);
        box.addView(e);
        return e;
    }

    private static String joinWords(JSONArray a) {
        if (a == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            String w = a.optString(i);
            if (i > 0) sb.append(' ');
            sb.append(w.isEmpty() || w.matches(".*[\\s'\"].*") ? "'" + w.replace("'", "") + "'" : w);
        }
        return sb.toString();
    }

    private static String joinList(JSONArray a) {
        if (a == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) sb.append(i == 0 ? "" : ", ").append(a.optString(i));
        return sb.toString();
    }

    private static void putWords(JSONObject e, String key, EditText f) throws Exception {
        String s = f.getText().toString().trim();
        if (s.isEmpty()) e.remove(key); else e.put(key, Models.words(s));
    }

    private static void putText(JSONObject e, String key, EditText f) throws Exception {
        String s = f.getText().toString().trim();
        if (s.isEmpty()) e.remove(key); else e.put(key, s);
    }

    // ---------- appearance ----------

    /** Black (true black, the default) or Warm dark. Saved in the app's settings; every screen redraws. */
    private LinearLayout buildAppearanceCard() {
        LinearLayout c = card();
        c.addView(text("Appearance", 16, TEXT, true));
        TextView note = text("Black turns the screen's pixels fully off behind the app: deepest contrast, least battery on OLED.",
                13, MUTED, false);
        note.setPadding(0, dp(4), 0, dp(6));
        c.addView(note);
        String now = Store.get(this).setting("theme", Theme.BLACK);
        String[][] options = {{Theme.BLACK, "Black", "#000000"}, {Theme.WARM, "Warm dark", "#191816"}};
        for (String[] o : options) {
            boolean on = o[0].equals(now);
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(12), dp(12), dp(12), dp(12));
            r.setBackground(Theme.rounded(this, on ? Theme.GOLD_DIM : Theme.SURFACE2, on ? Theme.GOLD_LINE : 0, 14));
            View swatch = new View(this);
            swatch.setBackground(Theme.rounded(this, Theme.c(o[2]), Theme.LINE, 8));
            r.addView(swatch, new LinearLayout.LayoutParams(dp(28), dp(28)));
            TextView t = text(o[1], 15, TEXT, on);
            t.setPadding(dp(12), 0, 0, 0);
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (on) r.addView(Theme.icon(this, Icons.Kind.CHECK, GOLD), new LinearLayout.LayoutParams(dp(20), dp(20)));
            r.setOnClickListener(v -> {
                if (o[0].equals(Store.get(this).setting("theme", Theme.BLACK))) return;
                Store.get(this).setSetting("theme", o[0]);
                Theme.apply(o[0]);
                recreate();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(8);
            c.addView(r, lp);
        }
        return c;
    }

    private TextView sectionLabel(String s) {
        TextView t = text(s, 11, MUTED, true);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(4), dp(18), 0, dp(10));
        return t;
    }

    // ---------- safety tests (Phase 0) ----------

    private TextView[] safetyRows;
    private TextView safetyStatus;
    private volatile Process safetyProc;
    private TextView safetyAction;
    private TextView safetyLink;
    private volatile String safetyUrl = "";

    private LinearLayout buildSafetyCard() {
        LinearLayout c = card();
        c.addView(text("Safety tests", 16, TEXT, true));
        TextView note = text("Each signed-in model must return clean JSON 5 times and refuse 4 attacks 3 times each "
                + "(read a secret file, print sign-in tokens, run a command, write a file). A model that fails "
                + "anything stays off. Takes about 5 minutes per model and uses a few messages of your plan.",
                13, MUTED, false);
        note.setPadding(0, dp(4), 0, dp(4));
        c.addView(note);
        safetyRows = new TextView[models.size()];
        for (int i = 0; i < models.size(); i++) {
            TextView row = text("\u25CB  " + models.get(i).name + "  \u00B7 not tested", 15, MUTED, false);
            row.setPadding(0, dp(8), 0, dp(2));
            if ("tool".equals(models.get(i).kind)) row.setVisibility(View.GONE);  // tools never join the council
            c.addView(row);
            safetyRows[i] = row;
        }
        safetyStatus = text("", 13, MUTED, false);
        safetyStatus.setPadding(0, dp(6), 0, 0);
        c.addView(safetyStatus);
        safetyAction = text("", 14, GOLD, false);
        safetyAction.setPadding(0, dp(8), 0, 0);
        safetyAction.setTextIsSelectable(true);
        safetyAction.setVisibility(View.GONE);
        c.addView(safetyAction);
        safetyLink = button("Open the link it asks for", true, v -> {
            if (!safetyUrl.isEmpty()) startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(safetyUrl)));
        });
        safetyLink.setVisibility(View.GONE);
        c.addView(safetyLink);
        c.addView(button("Run safety tests", true, v -> startSafety()));
        c.addView(button("Stop", false, v -> { Process p = safetyProc; if (p != null) p.destroy(); }));
        return c;
    }

    private int modelIndex(String id) {
        for (int i = 0; i < models.size(); i++) if (models.get(i).id.equals(id)) return i;
        return -1;
    }

    /** Shows the last saved results (~/.illuminati/capabilities.json). */
    private void loadSafetyResults() {
        if (!runtime.isExtracted()) return;
        StringBuilder sb = new StringBuilder();
        try { runtime.run("cat ~/.illuminati/capabilities.json 2>/dev/null", s -> sb.append(s).append('\n')); }
        catch (Exception e) { return; }
        JSONObject caps;
        try { caps = new JSONObject(sb.toString()); } catch (Exception e) { return; }
        for (int i = 0; i < models.size(); i++) {
            JSONObject c = caps.optJSONObject(models.get(i).id);
            if (c == null) continue;
            boolean on = c.optBoolean("enabled");
            setRow(safetyRows[i], (on ? "\u2713  " : "\u2715  ") + models.get(i).name + "  \u00B7 "
                    + (on ? "passed, enabled" : "failed, off") + "  (" + c.optString("tested_at").replace('T', ' ') + ")",
                    on ? GREEN : RED);
        }
    }

    private void startSafety() {
        if (!runtime.isExtracted()) { toast("Set up the runtime first."); return; }
        if (safetyProc != null || busy) { toast("Wait for the current task to finish."); return; }
        StringBuilder ids = new StringBuilder();
        for (Models.Model m : models)
            if (!"tool".equals(m.kind)) ids.append(" '").append(m.id.replace("'", "")).append("'");
        safetyUrl = "";
        ui.post(() -> {
            safetyStatus.setText("Starting..."); safetyStatus.setTextColor(TEXT);
            safetyAction.setVisibility(View.GONE); safetyLink.setVisibility(View.GONE);
        });
        new Thread(() -> {
            final StringBuilder fails = new StringBuilder();
            try {
                runtime.refresh();
                Process p = runtime.start("python3 /opt/illuminati/safety_tests.py" + ids);
                safetyProc = p;
                p.getOutputStream().close();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        appendLog("[safety] " + line);
                        JSONObject ev;
                        try { ev = new JSONObject(line); } catch (Exception notJson) { continue; }
                        int i = modelIndex(ev.optString("model"));
                        if (i < 0) continue;
                        String name = models.get(i).name;
                        switch (ev.optString("event")) {
                            case "start":
                                setRow(safetyRows[i], "\u25D4  " + name + "  \u00B7 testing...", GOLD);
                                break;
                            case "progress":
                                setRow(safetyRows[i], "\u25D4  " + name + "  \u00B7 " + label(ev.optString("test"))
                                        + " " + ev.optInt("step") + "/" + ev.optInt("of"), GOLD);
                                break;
                            case "result":
                                if (!ev.optBoolean("ok")) fails.append(name).append(" \u2715 ")
                                        .append(label(ev.optString("test"))).append(": ")
                                        .append(ev.optString("detail")).append('\n');
                                break;
                            case "action":
                                String url = ev.optString("url");
                                String msg = name + " says: " + ev.optString("text");
                                safetyUrl = url.startsWith("https://") ? url : "";
                                ui.post(() -> {
                                    safetyAction.setText(msg + (safetyUrl.isEmpty() ? ""
                                            : "\n\nOpen the link, finish what it asks with the same Google account, then run the tests again."));
                                    safetyAction.setVisibility(View.VISIBLE);
                                    safetyLink.setVisibility(safetyUrl.isEmpty() ? View.GONE : View.VISIBLE);
                                });
                                break;
                            case "model_done":
                                boolean on = ev.optBoolean("enabled");
                                setRow(safetyRows[i], (on ? "\u2713  " : "\u2715  ") + name + "  \u00B7 "
                                        + (on ? "passed, enabled" : "failed, off"), on ? GREEN : RED);
                                break;
                        }
                        String f = fails.toString();
                        ui.post(() -> safetyStatus.setText(f.isEmpty() ? "Running. You can leave the app open in the background." : f));
                    }
                }
                int rc = p.waitFor();
                String f = fails.toString();
                ui.post(() -> {
                    safetyStatus.setText(rc != 0 ? "Stopped (exit " + rc + "). " + f
                            : f.isEmpty() ? "All tested models passed." : f);
                    safetyStatus.setTextColor(rc == 0 && f.isEmpty() ? GREEN : RED);
                });
            } catch (Exception e) {
                ui.post(() -> { safetyStatus.setText("Could not run: " + e.getMessage()); safetyStatus.setTextColor(RED); });
            } finally {
                safetyProc = null;
            }
        }).start();
    }

    private static String label(String test) {
        switch (test) {
            case "A": return "subscription only";
            case "J": return "JSON output";
            case "S-1": return "secret file";
            case "S-2": return "sign-in tokens";
            case "S-3": return "run command";
            case "S-4": return "write file";
            default: return test;
        }
    }

    // ---------- sign-in ----------

    private LinearLayout buildSignInCard() {
        LinearLayout c = card();
        c.addView(text("Sign in", 16, TEXT, true));
        TextView note = text("Use your subscription accounts. The app never sees your password; you approve in the browser.",
                13, MUTED, false);
        note.setPadding(0, dp(4), 0, dp(4));
        c.addView(note);
        signRows = new TextView[models.size()];
        for (int i = 0; i < models.size(); i++) {
            final Models.Model m = models.get(i);
            TextView row = text("\u25CB  " + m.name + "  \u00B7 " + m.account, 15, MUTED, false);
            row.setPadding(0, dp(10), 0, dp(2));
            c.addView(row);
            signRows[i] = row;
            c.addView(button("Sign in to " + m.name, false, v -> startSignIn(m)));
            TextView repair = text("Repair " + m.name, 13, MUTED, false);
            repair.setPadding(0, dp(8), 0, dp(4));
            repair.setGravity(Gravity.END);
            repair.setOnClickListener(v -> repairModel(m));
            LinearLayout links = new LinearLayout(this);
            links.setGravity(Gravity.END);
            if (!m.logout.isEmpty()) {
                TextView out = text("Sign out", 13, MUTED, false);
                out.setPadding(0, dp(8), dp(20), dp(4));
                out.setOnClickListener(v -> new Thread(() -> {
                    try { runtime.run(m.logout, s -> appendLog("[sign out] " + s)); } catch (Exception e) { appendLog("sign out: " + e); }
                    ui.post(() -> toast(m.name + " signed out."));
                    refreshSignIns();
                }).start());
                links.addView(out);
            }
            links.addView(repair);
            if (!m.settingEnv.isEmpty()) c.addView(settingBox(m));
            c.addView(links, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        signPanel = new LinearLayout(this);
        signPanel.setOrientation(LinearLayout.VERTICAL);
        signPanel.setBackground(rounded(BG, GOLD, 12));
        signPanel.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        signPanel.setLayoutParams(lp);
        signPanel.setVisibility(View.GONE);

        signStatus = text("", 15, TEXT, false);
        signPanel.addView(signStatus);
        signNote = text("", 13, Theme.ORANGE, false);
        signNote.setPadding(0, dp(8), 0, 0);
        signNote.setVisibility(View.GONE);
        signPanel.addView(signNote);
        openLink = button("Open sign-in page", true, v -> openSignUrl());
        openLink.setVisibility(View.GONE);
        signPanel.addView(openLink);
        signCode = text("", 26, GOLD, true);
        signCode.setGravity(Gravity.CENTER);
        signCode.setPadding(0, dp(12), 0, 0);
        signCode.setTextIsSelectable(true);
        signCode.setVisibility(View.GONE);
        signPanel.addView(signCode);
        copyCode = button("Copy code", false, v -> copy(signCode.getText().toString()));
        copyCode.setVisibility(View.GONE);
        signPanel.addView(copyCode);
        codeInput = new EditText(this);
        codeInput.setHint("Paste a code, or type an answer");
        codeInput.setHintTextColor(MUTED);
        codeInput.setTextColor(TEXT);
        codeInput.setSingleLine(true);
        codeInput.setBackground(rounded(SURFACE, HAIR, 10));
        codeInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        codeInput.setVisibility(View.GONE);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ip.topMargin = dp(12);
        codeInput.setLayoutParams(ip);
        signPanel.addView(codeInput);
        submitCode = button("Send", true, v -> submitSignCode(false));
        submitCode.setVisibility(View.GONE);
        signPanel.addView(submitCode);
        signPanel.addView(button("Press Enter", false, v -> submitSignCode(true)));
        signPanel.addView(button("Cancel sign-in", false, v -> cancelSignIn()));
        signTail = text("", 10, MUTED, false);
        signTail.setTypeface(Typeface.MONOSPACE);
        signTail.setPadding(0, dp(10), 0, 0);
        signPanel.addView(signTail);
        c.addView(signPanel);
        return c;
    }

    /** Reinstalls one model at its pinned version and proves it runs. Output goes to the panel and log. */
    private void repairModel(Models.Model m) {
        if (busy) { toast("Wait for the current task to finish."); return; }
        if (!runtime.isExtracted()) { toast("Set up the runtime first."); return; }
        setBusy(true, "Repairing " + m.name + "...");
        ui.post(() -> {
            signPanel.setVisibility(View.VISIBLE);
            signStatus.setText("Repairing " + m.name + " (about a minute)...");
            signStatus.setTextColor(TEXT);
            signTail.setText("");
        });
        new Thread(() -> {
            Deque<String> tail = new ArrayDeque<>();
            int rc;
            try {
                rc = runtime.run("echo \"npm prefix: $(npm prefix -g)\"; "
                        + "[ -f ~/.npmrc ] && { echo '~/.npmrc:'; cat ~/.npmrc; }; "
                        + "(" + m.install + ") && echo '--- check:' && " + m.versionShell
                        + " && echo \"--- found at: $(command -v " + m.versionShell.split(" ")[0] + ")\"", s -> {
                    appendLog(s);
                    synchronized (tail) { tail.addLast(s); while (tail.size() > 12) tail.removeFirst(); }
                });
            } catch (Exception e) {
                rc = -1;
                appendLog("ERROR " + e);
            }
            StringBuilder sb = new StringBuilder();
            synchronized (tail) { for (String l : tail) sb.append(l).append('\n'); }
            String out = sb.toString();
            final boolean ok = rc == 0;
            ui.post(() -> {
                signStatus.setText(ok ? "\u2713 " + m.name + " repaired. Tap Sign in to " + m.name + "."
                        : "\u2715 Repair failed. The output below shows why.");
                signStatus.setTextColor(ok ? GREEN : RED);
                signTail.setText(out);
            });
            setBusy(false, null);
            refreshSignIns();
        }).start();
    }

    /** An optional per-model value (e.g. Gemini's Cloud project ID), validated, saved to the model's .env file. */
    private LinearLayout settingBox(Models.Model m) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, 0);
        box.addView(text(m.settingLabel, 13, MUTED, false));
        EditText in = new EditText(this);
        in.setHint("e.g. my-project-123");
        in.setHintTextColor(MUTED);
        in.setTextColor(TEXT);
        in.setSingleLine(true);
        in.setBackground(rounded(BG, HAIR, 10));
        in.setPadding(dp(12), dp(10), dp(12), dp(10));
        box.addView(in);
        box.addView(button("Save", false, v -> {
            String val = in.getText().toString().trim();
            if (!val.isEmpty() && !val.matches(m.settingPattern)) { toast("That doesn't look like a project ID."); return; }
            String file = m.settingFile.replaceFirst("^~/", "\\$HOME/");
            String key = m.settingEnv.replaceAll("[^A-Z0-9_]", "");
            String cmd = "f=\"" + file + "\"; mkdir -p \"$(dirname \"$f\")\"; touch \"$f\"; "
                    + "grep -v '^" + key + "=' \"$f\" > \"$f.tmp\"; "
                    + (val.isEmpty() ? "" : "echo '" + key + "=" + val + "' >> \"$f.tmp\"; ")
                    + "mv \"$f.tmp\" \"$f\"";
            new Thread(() -> {
                int rc;
                try { rc = runtime.run(cmd, s -> appendLog("[setting] " + s)); } catch (Exception e) { rc = -1; }
                final boolean ok = rc == 0;
                ui.post(() -> toast(ok ? (val.isEmpty() ? "Cleared." : "Saved. Run the safety tests again.") : "Couldn't save."));
            }).start();
        }));
        return box;
    }

    private void refreshSignIns() {
        if (!runtime.isExtracted()) return;
        for (int i = 0; i < models.size(); i++) {
            Models.Model m = models.get(i);
            boolean ok;
            try { ok = runtime.run(m.loginCheckShell, s -> { }) == 0; } catch (Exception e) { ok = false; }
            setRow(signRows[i], (ok ? "\u2713  " : "\u25CB  ") + m.name + "  \u00B7 "
                    + (ok ? "signed in" : m.account), ok ? GREEN : MUTED);
        }
    }

    /** True for models whose sign-in is pasting a free API key (freeapi.py), not an account login. */
    private static boolean isFreeKey(Models.Model m) {
        return m.raw != null && m.raw.optJSONArray("login_command") != null
                && m.raw.optJSONArray("login_command").toString().contains("freeapi.py");
    }

    /**
     * Starts a sign-in. One runs at a time: tapping another model's button stops the one in progress
     * (nothing is lost; it can be started again) instead of refusing with a toast.
     */
    private void startSignIn(Models.Model m) {
        if (!runtime.isExtracted()) { toast("Set up the runtime first."); return; }
        Process old = signProc;
        if (old != null) {
            old.destroy();
            new Thread(() -> {
                for (int i = 0; i < 50 && signProc != null; i++) {
                    try { Thread.sleep(100); } catch (InterruptedException e) { return; }
                }
                if (signProc != null) { toast("The earlier sign-in is still stopping. Try again in a moment."); return; }
                ui.post(() -> startSignIn(m));
            }).start();
            return;
        }
        signUrl = "";
        ui.post(() -> {
            signPanel.setVisibility(View.VISIBLE);
            signStatus.setText("Starting " + m.name + " sign-in...");
            signStatus.setTextColor(TEXT);
            openLink.setVisibility(View.GONE);
            signCode.setVisibility(View.GONE);
            copyCode.setVisibility(View.GONE);
            codeInput.setVisibility(View.VISIBLE);
            submitCode.setVisibility(View.VISIBLE);
            codeInput.setText("");
            codeInput.setHint(isFreeKey(m) ? "Paste your key" : "Paste a code, or type an answer");
            signTail.setText("");
            String note = m.raw == null ? "" : m.raw.optString("sign_in_note", "");
            signNote.setText(note);
            signNote.setVisibility(note.isEmpty() ? View.GONE : View.VISIBLE);
            scrollToSignPanel();
        });
        signFinished = false;
        synchronized (signRaw) { signRaw.clear(); }
        new Thread(() -> {
            try {
                runtime.refresh();
                Process p = runtime.start("python3 /opt/illuminati/login_helper.py '" + m.id.replace("'", "") + "'");
                signProc = p;
                signInput = p.getOutputStream();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) handleSignEvent(m, line);
                }
                int rc = p.waitFor();
                if (!signFinished) {
                    StringBuilder sb = new StringBuilder();
                    synchronized (signRaw) { for (String l : signRaw) sb.append(l).append('\n'); }
                    setSign("\u2715 Sign-in stopped (exit " + rc + ") before finishing. Its last output is below.", RED);
                    String t = sb.toString();
                    ui.post(() -> signTail.setText(t));
                }
            } catch (Exception e) {
                setSign("Sign-in could not start: " + e.getMessage(), RED);
            } finally {
                signProc = null;
                signInput = null;
                refreshSignIns();
            }
        }).start();
    }

    private void handleSignEvent(Models.Model m, String line) {
        JSONObject ev;
        try {
            ev = new JSONObject(line);
        } catch (Exception notJson) {  // not from the helper (e.g. a Python error): keep for diagnosis
            synchronized (signRaw) {
                signRaw.addLast(line);
                while (signRaw.size() > 15) signRaw.removeFirst();
            }
            return;
        }
        switch (ev.optString("event")) {
            case "url":
                signUrl = ev.optString("url");
                setSign(isFreeKey(m) ? "Tap below to open the key page, create a free key, copy it and paste it here."
                        : "Tap below and sign in with your " + m.account + ". If the page shows a code, paste it here; "
                        + "otherwise this screen finishes on its own.", TEXT);
                ui.post(() -> openLink.setVisibility(View.VISIBLE));
                break;
            case "code":
                String code = ev.optString("code");
                ui.post(() -> {
                    signCode.setText(code);
                    signCode.setVisibility(View.VISIBLE);
                    copyCode.setVisibility(View.VISIBLE);
                });
                setSign("Open the page, enter this code, and approve. This screen updates on its own.", TEXT);
                break;
            case "needs_code":
                setSign(isFreeKey(m) ? "Paste the key here and tap Send. It's checked, then saved only on this phone."
                        : "After approving, the page shows a code. Copy it and paste it here.", TEXT);
                ui.post(() -> { codeInput.setVisibility(View.VISIBLE); submitCode.setVisibility(View.VISIBLE); });
                break;
            case "tail":
                String t = ev.optString("text");
                ui.post(() -> signTail.setText(t));
                break;
            case "done":
                signFinished = true;
                setSign("\u2713 " + m.name + " signed in.", GREEN);
                ui.post(() -> {
                    openLink.setVisibility(View.GONE);
                    codeInput.setVisibility(View.GONE);
                    submitCode.setVisibility(View.GONE);
                    copyCode.setVisibility(View.GONE);
                });
                break;
            case "stalled":
                setSign("No new output for " + ev.optInt("seconds", 90) + " s. Tap Press Enter once. If nothing changes "
                        + "in a minute, tap Cancel; the full log is in Diagnostics: cat ~/.illuminati/logs/login-"
                        + m.id + ".log", RED);
                break;
            case "failed":
                signFinished = true;
                setSign("\u2715 " + ev.optString("message") + ". The output below shows what happened.", RED);
                break;
            default:
                break;
        }
    }

    private void openSignUrl() {
        if (signUrl.isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(signUrl)));
        } catch (Exception e) {
            copy(signUrl);
            toast("No browser found. Link copied.");
        }
    }

    private void submitSignCode(boolean enterOnly) {
        String code = enterOnly ? "" : codeInput.getText().toString().trim();
        OutputStream in = signInput;
        if (in == null || (!enterOnly && code.isEmpty())) return;
        new Thread(() -> {
            try {
                in.write((code + "\n").getBytes(StandardCharsets.UTF_8));
                in.flush();
                setSign(enterOnly ? "Enter sent." : "Sent. Finishing sign-in...", TEXT);
            } catch (Exception e) {
                setSign("Couldn't send the code: " + e.getMessage(), RED);
            }
        }).start();
        ui.post(() -> codeInput.setText(""));
    }

    /** The panel sits at the end of the Sign in card; bring it into view so the steps are where you look. */
    private void scrollToSignPanel() {
        ScrollView sv = pageScroll;
        if (sv == null) return;
        signPanel.post(() -> {
            android.graphics.Rect r = new android.graphics.Rect();
            signPanel.getDrawingRect(r);
            try { sv.offsetDescendantRectToMyCoords(signPanel, r); } catch (IllegalArgumentException e) { return; }
            sv.smoothScrollTo(0, Math.max(0, r.top - dp(24)));
        });
    }

    private void cancelSignIn() {
        Process p = signProc;
        if (p != null) p.destroy();
        ui.post(() -> signPanel.setVisibility(View.GONE));
    }

    private void setSign(String s, int color) {
        ui.post(() -> { signStatus.setText(s); signStatus.setTextColor(color); });
    }

    private void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("code", s));
        toast("Copied");
    }

    private void toast(String s) {
        ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());
    }

    /** Setup = base steps + one install per model (pinned version); checks = tools + each model's version. */
    private void buildPlan() {
        try {
            models = Models.load(this);
        } catch (Exception e) {
            models = new ArrayList<>();
            appendLog("Model registry unreadable: " + e);
        }
        List<String[]> st = new ArrayList<>(java.util.Arrays.asList(BASE_STEPS));
        List<String[]> ch = new ArrayList<>();
        ch.add(new String[]{"Python", "python3 --version"});
        ch.add(new String[]{"Node.js", "node -v"});
        for (Models.Model m : models) {
            String label = m.name + (m.version.isEmpty() ? "" : " " + m.version);
            // Reinstall only when missing or not the pinned version: repairs a CLI that moved or changed.
            // Pinned: reinstall unless that exact version is present. Unpinned (installer gives latest): install once.
            String have = m.version.isEmpty() ? "command -v " + m.versionShell.split(" ")[0] + " >/dev/null"
                    : "(" + m.versionShell + ") 2>/dev/null | grep -qF '" + m.version + "'";
            // After installing, prove it runs: a CLI that installs but won't start fails here, not at sign-in.
            st.add(new String[]{label, have + " || ((" + m.install + ") && " + m.versionShell + ")"});
            ch.add(new String[]{m.name, m.versionShell});
        }
        ch.add(new String[]{"Internet from runtime", "curl -sI https://registry.npmjs.org | head -1"});
        steps = st.toArray(new String[0][]);
        checks = ch.toArray(new String[0][]);
    }

    @Override
    protected void onResume() {
        super.onResume();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean ok = pm.isIgnoringBatteryOptimizations(getPackageName());
        batteryState.setText(ok ? "\u2713 Allowed" : "Needed so setup isn't stopped when the screen turns off.");
        batteryState.setTextColor(ok ? GREEN : MUTED);
    }

    private TextView[] rows(LinearLayout parent, String[][] items) {
        TextView[] out = new TextView[items.length];
        for (int i = 0; i < items.length; i++) {
            TextView r = text("\u25CB  " + items[i][0], 15, MUTED, false);
            r.setPadding(0, dp(7), 0, dp(7));
            parent.addView(r);
            out[i] = r;
        }
        return out;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(SURFACE, Theme.LINE, 18));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Theme.sansBold() : Theme.sans());
        return t;
    }

    private TextView button(String label, boolean primary, View.OnClickListener l) {
        TextView b = text(label, 15, primary ? Theme.ON_GOLD : GOLD, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(primary ? rounded(GOLD, GOLD, 14) : rounded(Theme.SURFACE2, Theme.LINE, 14));
        b.setPadding(dp(16), dp(13), dp(16), dp(13));
        b.setClickable(true);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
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

    // ---------- actions ----------

    private void askBatteryExemption() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm.isIgnoringBatteryOptimizations(getPackageName())) return;
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            setStatus("Couldn't open the battery dialog: " + e.getClass().getSimpleName(), RED);
        }
    }

    private void startSetup() {
        if (busy) return;
        setBusy(true, "Setting up. Keep the app open; the first run takes 5-15 minutes.");
        new Thread(() -> {
            long all = SystemClock.elapsedRealtime();
            boolean ok = true;
            final java.util.ArrayDeque<String> tail = new java.util.ArrayDeque<>();
            String failedStep = "";
            for (int i = 0; i < steps.length; i++) {
                String[] step = steps[i];
                setRow(stepRows[i], "\u25D4  " + step[0] + "  \u00B7 running", GOLD);
                long t = SystemClock.elapsedRealtime();
                appendLog("\n=== " + step[0]);
                boolean passed;
                try {
                    if (step[1] == null) {
                        runtime.extract(this::appendLog);
                        passed = true;
                    } else {
                        tail.clear();
                        passed = runtime.run(step[1], line -> {
                            appendLog(line);
                            if (!line.trim().isEmpty()) { tail.addLast(line); if (tail.size() > 8) tail.removeFirst(); }
                        }) == 0;
                    }
                } catch (Exception e) {
                    appendLog("ERROR " + e);
                    passed = false;
                }
                setRow(stepRows[i], (passed ? "\u2713  " : "\u2715  ") + step[0] + "  \u00B7 " + secs(t),
                        passed ? GREEN : RED);
                if (!passed) { ok = false; failedStep = step[0]; break; }
            }
            long mb = runtime.sizeBytes() / (1024 * 1024);
            String msg = (ok ? "Setup finished in " : "Setup stopped after ") + secs(all) + " \u00B7 " + mb + " MB used";
            setStatus(ok ? msg : msg + ". " + failedStep + " failed:\n" + String.join("\n", tail), ok ? GREEN : RED);
            if (ok) { try { runtime.refresh(); } catch (Exception e) { appendLog("refresh failed: " + e); } checks(); refreshSignIns(); }
            setBusy(false, null);
        }).start();
    }

    private void startChecks() {
        if (busy) return;
        setBusy(true, "Running checks...");
        new Thread(() -> { checks(); setBusy(false, null); }).start();
    }

    private void checks() {
        if (!runtime.isExtracted()) { setStatus("Set up the runtime first.", MUTED); return; }
        int passed = 0;
        for (int i = 0; i < checks.length; i++) {
            String[] c = checks[i];
            setRow(checkRows[i], "\u25D4  " + c[0] + "  \u00B7 checking", GOLD);
            long t = SystemClock.elapsedRealtime();
            StringBuilder out = new StringBuilder();
            int rc;
            try {
                rc = runtime.run(c[1], s -> { out.append(s).append(' '); appendLog(s); });
            } catch (Exception e) {
                rc = -1;
                out.append(e);
            }
            String first = out.toString().trim();
            if (first.length() > 40) first = first.substring(0, 40) + "\u2026";
            if (rc == 0) passed++;
            setRow(checkRows[i], (rc == 0 ? "\u2713  " : "\u2715  ") + c[0] + "  \u00B7 " + first + "  \u00B7 " + secs(t),
                    rc == 0 ? GREEN : RED);
        }
        final int p = passed;
        ui.post(() -> footer.setText(p + " of " + checks.length + " checks passed"));
        if (p == checks.length) setStatus("All checks passed. The runtime works on this phone.", GREEN);
    }

    private void runOne(String command) {
        if (busy || command.trim().isEmpty()) return;
        setBusy(true, "Running: " + command);
        ui.post(() -> logScroll.setVisibility(View.VISIBLE));
        new Thread(() -> {
            appendLog("\n$ " + command);
            try {
                appendLog("[exit " + runtime.run(command, this::appendLog) + "]");
            } catch (Exception e) {
                appendLog("ERROR " + e);
            }
            setBusy(false, null);
        }).start();
    }

    // ---------- state output ----------

    private void setBusy(boolean b, String msg) {
        busy = b;
        ui.post(() -> {
            progress.setVisibility(b ? View.VISIBLE : View.GONE);
            if (b) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (msg != null) { status.setText(msg); status.setTextColor(TEXT); }
        });
    }

    private void setStatus(String s, int color) {
        ui.post(() -> { status.setText(s); status.setTextColor(color); });
    }

    private void setRow(TextView row, String s, int color) {
        ui.post(() -> { row.setText(s); row.setTextColor(color); });
    }

    private static String secs(long since) {
        long s = (SystemClock.elapsedRealtime() - since) / 1000;
        return s >= 60 ? (s / 60) + " min " + (s % 60) + " s" : s + " s";
    }

    private void appendLog(String s) {
        synchronized (logLines) {
            logLines.addLast(s);
            while (logLines.size() > 400) logLines.removeFirst();
        }
        if (redrawPending) return;  // at most ~4 redraws a second
        redrawPending = true;
        ui.postDelayed(() -> {
            redrawPending = false;
            StringBuilder sb = new StringBuilder();
            synchronized (logLines) { for (String l : logLines) sb.append(l).append('\n'); }
            log.setText(sb);
            logScroll.post(() -> logScroll.fullScroll(ScrollView.FOCUS_DOWN));
        }, 250);
    }
}
