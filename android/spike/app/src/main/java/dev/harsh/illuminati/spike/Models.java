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

    static List<Model> load(Context ctx) throws Exception {
        JSONArray arr = new JSONObject(readAsset(ctx)).getJSONArray("models");
        List<Model> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Model m = new Model();
            m.id = o.getString("id");
            m.name = o.getString("name");
            m.account = o.optString("account", "");
            m.version = o.optString("version", "");
            m.install = o.getString("install");
            m.versionShell = shell(o.getJSONArray("version_command"));
            m.loginCheckShell = o.has("login_check") ? shell(o.getJSONArray("login_check")) : "false";
            m.tokenFile = o.optString("login_token_file", "");
            m.tokenEnv = o.optString("token_env", "");
            m.logout = o.optString("logout", "");
            m.color = o.optString("color", "");
            m.kind = o.optString("kind", "model");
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
