package dev.harsh.illuminati.p0;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Phase 0 test T-6: start the backend in Termux through the RUN_COMMAND intent,
 * then measure how long /health takes to answer. Pass: within 10 s of the tap.
 */
public class MainActivity extends Activity {
    private static final String PERMISSION = "com.termux.permission.RUN_COMMAND";
    private static final String TERMUX_BASH = "/data/data/com.termux/files/usr/bin/bash";
    private static final String START_SCRIPT = "/data/data/com.termux/files/home/illuminati/phase0/start-backend.sh";
    private static final String HEALTH_URL = "http://127.0.0.1:8765/health";
    private static final long PASS_MS = 10_000;
    private static final long GIVE_UP_MS = 30_000;

    private TextView log;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 96, 48, 48);

        Button start = new Button(this);
        start.setText("Start backend (T-6)");
        start.setOnClickListener(v -> startBackend());
        Button health = new Button(this);
        health.setText("Check health");
        health.setOnClickListener(v -> new Thread(() -> say("health: " + checkHealth())).start());

        log = new TextView(this);
        log.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);

        root.addView(start);
        root.addView(health);
        root.addView(scroll);
        setContentView(root);

        if (checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{PERMISSION}, 1);
            say("Asking for 'Run commands in Termux environment'. If no prompt appears, allow it in "
                    + "Settings > Apps > Illuminati P0 > Permissions > Additional permissions.");
        }
    }

    private void startBackend() {
        if (checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            say("FAIL: RUN_COMMAND permission not granted.");
            return;
        }
        Intent intent = new Intent();
        intent.setClassName("com.termux", "com.termux.app.RunCommandService");
        intent.setAction("com.termux.RUN_COMMAND");
        intent.putExtra("com.termux.RUN_COMMAND_PATH", TERMUX_BASH);
        intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{START_SCRIPT});
        intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        final long t0 = SystemClock.elapsedRealtime();
        try {
            startService(intent);
            say("Start sent to Termux. Waiting for /health...");
        } catch (Exception e) {
            say("FAIL: could not reach Termux: " + e);
            return;
        }
        new Thread(() -> {
            while (SystemClock.elapsedRealtime() - t0 < GIVE_UP_MS) {
                String h = checkHealth();
                long ms = SystemClock.elapsedRealtime() - t0;
                if (h.contains("\"ok\":true")) {
                    say((ms <= PASS_MS ? "T-6 PASS" : "T-6 FAIL (slow)") + ": /health answered in " + ms + " ms");
                    return;
                }
                SystemClock.sleep(500);
            }
            say("T-6 FAIL: no /health answer within 30 s. Check phase0/results/backend.log in Termux.");
        }).start();
    }

    private String checkHealth() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(HEALTH_URL).openConnection();
            c.setConnectTimeout(800);
            c.setReadTimeout(800);
            try (InputStream in = c.getInputStream()) {
                StringBuilder sb = new StringBuilder();
                byte[] buf = new byte[256];
                int n;
                while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n));
                return sb.toString().replace(" ", "");
            }
        } catch (Exception e) {
            return "no answer (" + e.getClass().getSimpleName() + ")";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void say(String line) {
        ui.post(() -> log.append(line + "\n"));
    }
}
