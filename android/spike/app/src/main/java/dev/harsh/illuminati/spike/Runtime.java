package dev.harsh.illuminati.spike;

import android.content.Context;
import android.system.Os;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * The embedded Linux runtime: a Debian base in app-private storage, run through proot.
 * Nothing outside this app can reach it.
 */
final class Runtime {
    private final Context ctx;
    final File rootfs;
    private final File nativeDir;
    private final File tmp;

    Runtime(Context ctx) {
        this.ctx = ctx;
        this.rootfs = new File(ctx.getFilesDir(), "debian");
        this.nativeDir = new File(ctx.getApplicationInfo().nativeLibraryDir);
        this.tmp = new File(ctx.getCacheDir(), "proot-tmp");
    }

    boolean isExtracted() {
        return new File(rootfs, "usr/bin/bash").exists() && new File(rootfs, ".illuminati-ready").exists();
    }

    /** Unpacks the Debian base shipped in the APK. Safe to rerun. */
    void extract(Consumer<String> log) throws IOException {
        if (isExtracted()) {
            log.accept("Base already unpacked");
            return;
        }
        deleteRecursively(rootfs);
        rootfs.mkdirs();
        List<String[]> hardLinks = new ArrayList<>();
        int files = 0;
        byte[] buf = new byte[1 << 16];
        try (TarArchiveInputStream tar = new TarArchiveInputStream(openBase())) {
            TarArchiveEntry e;
            while ((e = tar.getNextEntry()) != null) {
                String name = e.getName();
                if (("/" + name + "/").contains("/../")) continue;  // never write outside the rootfs
                File out = new File(rootfs, name);
                if (e.isDirectory()) {
                    out.mkdirs();
                    chmod(out, e.getMode());
                } else if (e.isSymbolicLink()) {
                    out.getParentFile().mkdirs();
                    try { Os.symlink(e.getLinkName(), out.getPath()); } catch (Exception ignored) { }
                } else if (e.isLink()) {
                    hardLinks.add(new String[]{e.getLinkName(), name});
                } else if (e.isFile()) {
                    out.getParentFile().mkdirs();
                    try (OutputStream os = new FileOutputStream(out)) {
                        int n;
                        while ((n = tar.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    chmod(out, e.getMode());
                    if (++files % 2000 == 0) log.accept("Unpacked " + files + " files...");
                }
                // device files, fifos: skipped (proot binds the real /dev)
            }
        }
        for (String[] hl : hardLinks) {  // copy, since hard links may not be allowed
            File src = new File(rootfs, hl[0]), dst = new File(rootfs, hl[1]);
            if (src.isFile()) {
                dst.getParentFile().mkdirs();
                Files.copy(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                dst.setExecutable(src.canExecute(), false);
            }
        }
        configure();
        new File(rootfs, ".illuminati-ready").createNewFile();
        refresh();
        log.accept("Unpacked " + files + " files");
    }

    /** The build tools may store the base gunzipped as "debian-rootfs.tar"; accept either form. */
    private InputStream openBase() throws IOException {
        try {
            return new BufferedInputStream(ctx.getAssets().open("debian-rootfs.tar"), 1 << 16);
        } catch (IOException notThere) {
            return new GZIPInputStream(new BufferedInputStream(ctx.getAssets().open("debian-rootfs.tar.gz"), 1 << 16));
        }
    }

    /** DNS, hosts, apt settings and fake /proc files that Android hides from apps. */
    private void configure() throws IOException {
        write("etc/resolv.conf", "nameserver 1.1.1.1\nnameserver 8.8.8.8\n");
        write("etc/hosts", "127.0.0.1 localhost\n::1 localhost\n");
        write("etc/apt/apt.conf.d/99illuminati", "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n");
        writeProfile();
        write("proc-fake/stat", "cpu  1957 0 2877 93280 262 342 254 87 0 0\ncpu0 31 0 226 12027 82 10 4 9 0 0\n"
                + "intr 0\nctxt 0\nbtime 0\nprocesses 0\nprocs_running 1\nprocs_blocked 0\n");
        write("proc-fake/loadavg", "0.12 0.07 0.02 2/165 765\n");
        write("proc-fake/uptime", "124.08 932.80\n");
        write("proc-fake/version", "Linux version 6.0.0 (illuminati) #1 SMP PREEMPT\n");
        write("proc-fake/vmstat", "nr_free_pages 1000000\n");
        new File(rootfs, "tmp").mkdirs();
        chmod(new File(rootfs, "tmp"), 01777);
    }

    /** Runs a command inside the runtime with bash -lc. Streams output; returns the exit code. */
    int run(String command, Consumer<String> line) throws IOException, InterruptedException {
        Process p = start(command);
        p.getOutputStream().close();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String s;
            while ((s = r.readLine()) != null) line.accept(s);
        }
        return p.waitFor();
    }

    /** Starts a command inside the runtime and leaves its input open (for the sign-in helper). */
    Process start(String command) throws IOException {
        tmp.mkdirs();
        List<String> cmd = new ArrayList<>();
        cmd.add(new File(nativeDir, "libproot.so").getPath());
        cmd.add("--kill-on-exit");
        cmd.add("--link2symlink");
        cmd.add("-0");
        cmd.add("-r"); cmd.add(rootfs.getPath());
        for (String b : new String[]{"/dev", "/proc", "/sys", "/dev/urandom:/dev/random"}) {
            cmd.add("-b"); cmd.add(b);
        }
        for (String f : new String[]{"stat", "loadavg", "uptime", "version", "vmstat"}) {
            File fake = new File(rootfs, "proc-fake/" + f);
            if (fake.exists()) { cmd.add("-b"); cmd.add(fake.getPath() + ":/proc/" + f); }
        }
        cmd.add("-w"); cmd.add("/root");
        cmd.add("/usr/bin/env"); cmd.add("-i");
        cmd.add("HOME=/root");
        cmd.add("USER=root");
        cmd.add("TERM=xterm-256color");
        cmd.add("TMPDIR=/tmp");
        cmd.add("PATH=/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        cmd.add("/bin/bash"); cmd.add("-lc"); cmd.add(command);

        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("PROOT_LOADER", new File(nativeDir, "libproot-loader.so").getPath());
        env.put("PROOT_TMP_DIR", tmp.getPath());
        env.put("LD_LIBRARY_PATH", nativeDir.getPath());
        return pb.start();
    }

    /** Runs on every app start: keeps the helper and the shell settings current in an existing runtime. */
    void refresh() throws IOException {
        if (!isExtracted()) return;
        copyAsset("login_helper.py", "opt/illuminati/login_helper.py");
        copyAsset("safety_tests.py", "opt/illuminati/safety_tests.py");
        copyAsset("with-keyring", "opt/illuminati/with-keyring");
        File pkg = new File(rootfs, "opt/illuminati/illuminati");
        pkg.mkdirs();
        new java.io.FileOutputStream(new File(pkg, "__init__.py")).close();
        for (String f : new String[]{"engine.py", "budget.py", "states.py", "repo.py", "usage.py", "freeapi.py", "connectors.py", "pictures.py"})
            copyAsset("council/illuminati/" + f, "opt/illuminati/illuminati/" + f);
        new File(rootfs, "opt/illuminati/with-keyring").setExecutable(true, false);
        writeRegistry();
        writeProfile();
    }

    /** The registry the runtime reads: built-in models plus your own from Settings (Models.merged). */
    void writeRegistry() throws IOException {
        File out = new File(rootfs, "opt/illuminati/models.json");
        out.getParentFile().mkdirs();
        try {
            byte[] b = Models.merged(ctx).toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            File tmp = new File(out.getPath() + ".tmp");
            try (OutputStream os = new FileOutputStream(tmp)) { os.write(b); }
            if (!tmp.renameTo(out)) throw new IOException("couldn't write the model registry");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {  // a broken user file must not take the built-in models down
            copyAsset(Models.ASSET, "opt/illuminati/models.json");
        }
    }

    private void copyAsset(String asset, String rel) throws IOException {
        File out = new File(rootfs, rel);
        out.getParentFile().mkdirs();
        try (InputStream in = ctx.getAssets().open(asset); OutputStream os = new FileOutputStream(out)) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) os.write(b, 0, n);
        }
    }

    /** Shell profile: common settings plus, from the registry, each saved sign-in token as its env var. */
    private void writeProfile() throws IOException {
        StringBuilder sb = new StringBuilder()
                .append("export LANG=C.UTF-8\n")
                .append("export DISABLE_AUTOUPDATER=1\n")   // Claude Code: no self-update
                .append("export NO_UPDATE_NOTIFIER=1\n")
                .append("export PATH=\"$HOME/.local/bin:$PATH\"\n")
                // Pin npm's global install location: a CLI changing ~/.npmrc can't move the others' commands.
                .append("export NPM_CONFIG_PREFIX=/usr\n");
        try {
            for (Models.Model m : Models.load(ctx)) {
                if (m.tokenFile.isEmpty() || m.tokenEnv.isEmpty()) continue;
                String f = m.tokenFile.replace("~", "$HOME");
                sb.append("if [ -s \"").append(f).append("\" ]; then export ").append(m.tokenEnv)
                  .append("=\"$(cat \"").append(f).append("\")\"; fi\n");
            }
        } catch (Exception e) {
            throw new IOException("model registry unreadable: " + e.getMessage(), e);
        }
        write("etc/profile.d/illuminati.sh", sb.toString());
    }

    long sizeBytes() {
        return sizeOf(rootfs);
    }

    private static long sizeOf(File f) {
        if (Files.isSymbolicLink(f.toPath())) return 0;
        if (f.isFile()) return f.length();
        long total = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) total += sizeOf(k);
        return total;
    }

    private void write(String rel, String content) throws IOException {
        File f = new File(rootfs, rel);
        f.getParentFile().mkdirs();
        if (Files.isSymbolicLink(f.toPath())) f.delete();
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void chmod(File f, int mode) {
        try { Os.chmod(f.getPath(), mode & 07777); } catch (Exception ignored) { }
    }

    static void deleteRecursively(File f) {
        if (!Files.isSymbolicLink(f.toPath()) && f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursively(k);
        }
        f.delete();
    }
}
