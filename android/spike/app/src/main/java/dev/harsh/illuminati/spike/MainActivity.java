package dev.harsh.illuminati.spike;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Runtime spike: proves a self-contained APK can host Node, Python and the three CLIs.
 * Tap "Set up runtime" once; it shows each step's result and the measured numbers.
 */
public class MainActivity extends Activity {

    /** Setup steps: {label, command}. A null command means "unpack the base". */
    private static final String[][] STEPS = {
            {"Unpack Debian base", null},
            {"System packages", "apt-get update -q && DEBIAN_FRONTEND=noninteractive apt-get install -y -q "
                    + "--no-install-recommends ca-certificates curl git python3 python3-venv procps xz-utils"},
            {"Node.js 22", "node -v 2>/dev/null | grep -q '^v22' || "
                    + "(curl -fsSL https://deb.nodesource.com/setup_22.x | bash - && "
                    + "DEBIAN_FRONTEND=noninteractive apt-get install -y -q nodejs)"},
            {"Claude Code", "npm install -g --no-fund --no-audit @anthropic-ai/claude-code"},
            {"Codex CLI", "npm install -g --no-fund --no-audit @openai/codex && mkdir -p ~/.codex && "
                    + "(grep -q check_for_update_on_startup ~/.codex/config.toml 2>/dev/null || "
                    + "echo 'check_for_update_on_startup = false' >> ~/.codex/config.toml)"},
            {"Gemini CLI", "(npm install -g --no-fund --no-audit @google/gemini-cli || "
                    + "npm install -g --no-fund --no-audit --ignore-scripts @google/gemini-cli) && mkdir -p ~/.gemini && "
                    + "([ -s ~/.gemini/settings.json ] || echo '{\"general\":{\"disableAutoUpdate\":true}}' > ~/.gemini/settings.json)"},
    };

    /** Checks run after setup: {label, command}. Pass = exit code 0. */
    private static final String[][] CHECKS = {
            {"python3", "python3 --version"},
            {"node", "node -v"},
            {"claude", "claude --version"},
            {"codex", "codex --version"},
            {"gemini", "gemini --version"},
            {"network from runtime", "curl -sI https://registry.npmjs.org | head -1"},
    };

    private Runtime runtime;
    private TextView summary;
    private TextView log;
    private ScrollView logScroll;
    private Button setupButton;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Deque<String> logLines = new ArrayDeque<>();
    private volatile boolean busy;
    private volatile boolean redrawPending;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        runtime = new Runtime(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 96, 40, 24);

        TextView title = new TextView(this);
        title.setText("Illuminati Spike");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        Button battery = button("1. Allow running in the background (one dialog)", v -> askBatteryExemption());
        root.addView(battery);
        setupButton = button("2. Set up runtime", v -> startSetup());
        root.addView(setupButton);
        root.addView(button("3. Run checks again", v -> startChecks()));

        EditText cmd = new EditText(this);
        cmd.setHint("Command to run in the runtime, e.g. claude --help");
        cmd.setSingleLine(true);
        root.addView(cmd);
        root.addView(button("Run command", v -> runOne(cmd.getText().toString())));

        summary = new TextView(this);
        summary.setTextSize(15);
        summary.setTextIsSelectable(true);
        summary.setPadding(0, 24, 0, 16);
        root.addView(summary);

        log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextSize(11);
        log.setTextIsSelectable(true);
        logScroll = new ScrollView(this);
        logScroll.addView(log);
        root.addView(logScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        summary.setText(runtime.isExtracted() ? "Runtime found. Tap 3 to check it." : "Not set up yet. Tap 1, then 2.");
    }

    private Button button(String text, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private void askBatteryExemption() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm.isIgnoringBatteryOptimizations(getPackageName())) {
            addSummary("Background: already allowed");
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            addSummary("Could not open the battery dialog: " + e.getClass().getSimpleName());
        }
    }

    // ---------- work ----------

    private void startSetup() {
        if (busy) return;
        busy = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setSummary("Setting up. Keep the app open; the first run takes 5-15 minutes.\n");
        new Thread(() -> {
            long all = SystemClock.elapsedRealtime();
            boolean ok = true;
            for (String[] step : STEPS) {
                long t = SystemClock.elapsedRealtime();
                appendLog("\n=== " + step[0]);
                boolean passed;
                try {
                    if (step[1] == null) {
                        runtime.extract(this::appendLog);
                        passed = true;
                    } else {
                        passed = runtime.run(step[1], this::appendLog) == 0;
                    }
                } catch (Exception e) {
                    appendLog("ERROR " + e);
                    passed = false;
                }
                addSummary((passed ? "\u2705 " : "\u274C ") + step[0] + "  (" + secs(t) + ")");
                if (!passed) { ok = false; break; }
            }
            addSummary((ok ? "Setup finished" : "Setup stopped") + " in " + secs(all)
                    + ". Storage used: " + (runtime.sizeBytes() / (1024 * 1024)) + " MB");
            if (ok) checks();
            done();
        }).start();
    }

    private void startChecks() {
        if (busy) return;
        busy = true;
        new Thread(() -> { checks(); done(); }).start();
    }

    private void checks() {
        if (!runtime.isExtracted()) { addSummary("Set up the runtime first."); return; }
        addSummary("\nChecks:");
        for (String[] c : CHECKS) {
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
            if (first.length() > 60) first = first.substring(0, 60) + "...";
            addSummary((rc == 0 ? "\u2705 " : "\u274C ") + c[0] + ": " + first + "  (" + secs(t) + ")");
        }
    }

    private void runOne(String command) {
        if (busy || command.trim().isEmpty()) return;
        busy = true;
        new Thread(() -> {
            appendLog("\n$ " + command);
            try {
                int rc = runtime.run(command, this::appendLog);
                appendLog("[exit " + rc + "]");
            } catch (Exception e) {
                appendLog("ERROR " + e);
            }
            done();
        }).start();
    }

    private void done() {
        busy = false;
        ui.post(() -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
    }

    // ---------- output ----------

    private static String secs(long since) {
        return ((SystemClock.elapsedRealtime() - since) / 1000) + " s";
    }

    private void setSummary(String s) {
        ui.post(() -> summary.setText(s));
    }

    private void addSummary(String s) {
        ui.post(() -> summary.append(s + "\n"));
    }

    private void appendLog(String s) {
        synchronized (logLines) {
            logLines.addLast(s);
            while (logLines.size() > 400) logLines.removeFirst();
        }
        if (redrawPending) return;  // at most ~4 redraws a second, however fast lines arrive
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
