"""Sign-in helper. Runs inside the app's Debian runtime, standard library only.

Usage: python3 login_helper.py <model id>
Everything about a model comes from /opt/illuminati/models.json (the registry):
login_command, login_check, login_env, login_prepare, login_quit,
login_token_pattern / login_token_file. No model-specific code here.

Runs the login in a hidden pseudo-terminal and talks to the app over stdin/stdout
(no network port). One JSON object per line:
  {"event": "url", "url": "..."}          open this in the browser
  {"event": "code", "code": "ABCD-1234"}  show this device code
  {"event": "needs_code"}                 ask the user to paste the code from the browser
  {"event": "tail", "text": "..."}        last output, secrets and typed input hidden
  {"event": "stalled", "seconds": 90}     no new output for that long
Full redacted output: ~/.illuminati/logs/login-<id>.log (0600).
  {"event": "done"} / {"event": "failed", "message": "..."}
A line on stdin is typed into the login; an empty line presses Enter.
Credentials are never printed.
"""
import fcntl
import json
import os
import pty
import re
import select
import struct
import subprocess
import sys
import termios
import time
from urllib.parse import urlparse

REGISTRY = os.environ.get("ILLUMINATI_REGISTRY", "/opt/illuminati/models.json")
HOME = os.path.expanduser("~")
EXTRA_PATH = [os.path.join(HOME, ".local/bin"), "/usr/local/bin", "/usr/bin", "/bin"]
TIMEOUT_S = 600
STALL_S = 90
LOG_DIR = os.path.join(HOME, ".illuminati/logs")

ANSI = re.compile(r"\x1b\[[0-9;?<>=]*[ -/]*[@-~]|\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)|\x1b[()][A-Za-z0-9]|\x1b[=>]|\r")
URL = re.compile(r"https://[^\s\"'<>\x1b\x07]+")
OSC8 = re.compile(r"\x1b\]8;[^;]*;(https://[^\x07\x1b]+)(?:\x07|\x1b\\)")
DEVICE_CODE = re.compile(r"\b[A-Z0-9]{4,5}-[A-Z0-9]{4,5}\b")
SECRET = re.compile(r"gh[opsur]_[0-9A-Za-z]{20,}|sk-ant-[0-9A-Za-z_\-]+|eyJ[0-9A-Za-z_\-.]{20,}|ya29\.[0-9A-Za-z_\-.]+|1//[0-9A-Za-z_\-]{20,}|AIza[0-9A-Za-z_\-]{30,}|gsk_[0-9A-Za-z]{20,}|sk-or-v1-[0-9A-Za-z]{20,}")
CURSOR_RIGHT = re.compile(r"\x1b\[(\d*)C")  # terminals draw spaces this way; keep them as spaces
CODE_PROMPT = re.compile(r"(paste|enter).{0,40}code|authorization code", re.IGNORECASE)


def plain(raw):
    """Terminal output as text: cursor-right moves become spaces, other escapes are dropped."""
    return ANSI.sub("", CURSOR_RIGHT.sub(lambda m: " " * min(int(m.group(1) or 1), 40), raw))


def emit(**obj):
    sys.stdout.write(json.dumps(obj) + "\n")
    sys.stdout.flush()


def write_log(model_id, text):
    """Full sign-in output, already redacted, private to the app (0600)."""
    os.makedirs(LOG_DIR, mode=0o700, exist_ok=True)
    fd = os.open(os.path.join(LOG_DIR, f"login-{model_id}.log"), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(text)


def load_entry(model_id):
    with open(REGISTRY, encoding="utf-8") as f:
        for m in json.load(f)["models"]:
            if m["id"] == model_id:
                return m
    return None


def signed_in(entry, env):
    check = entry.get("login_check") or []
    if not check:
        return False
    return subprocess.run(check, env=env, cwd=HOME, capture_output=True).returncode == 0


def save_token(path, token):
    path = os.path.expanduser(path)
    os.makedirs(os.path.dirname(path), mode=0o700, exist_ok=True)
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(token)


def main(model_id):
    entry = load_entry(model_id)
    if not entry:
        emit(event="failed", message=f"no model '{model_id}' in the registry")
        return 2
    env = dict(os.environ, BROWSER="echo", TERM="xterm-256color", COLUMNS="1000")
    env["PATH"] = ":".join(EXTRA_PATH + [env.get("PATH", "")])
    env.update(entry.get("login_env") or {})
    argv = list(entry["login_command"])
    # Find the program exactly as the shell does (the same lookup the app's checks use).
    found = subprocess.run(["sh", "-c", 'command -v "$1"', "sh", argv[0]], env=env, cwd=HOME,
                           capture_output=True, text=True)
    exe = found.stdout.strip()
    if found.returncode != 0 or not exe:
        diag = subprocess.run(["sh", "-c",
                               'echo "looked in: $PATH"; ls -la "/usr/bin/$1" "/usr/local/bin/$1" "$HOME/.local/bin" 2>&1; '
                               'echo "npm global:"; npm ls -g --depth=0 2>&1 | head -20', "sh", argv[0]],
                              env=env, cwd=HOME, capture_output=True, text=True)
        emit(event="tail", text=SECRET.sub("[hidden]", (diag.stdout + diag.stderr)[-1500:]))
        emit(event="failed", message=f"{entry['name']} isn't installed. Tap 'Repair {entry['name']}'")
        return 1
    argv[0] = exe
    if entry.get("login_prepare"):
        subprocess.run(["sh", "-c", entry["login_prepare"]], env=env, cwd=HOME)
    token_re = re.compile(entry["login_token_pattern"]) if entry.get("login_token_pattern") else None

    master, slave = pty.openpty()
    fcntl.ioctl(slave, termios.TIOCSWINSZ, struct.pack("HHHH", 60, 1000, 0, 0))  # wide: no URL wrapping
    proc = subprocess.Popen(argv, stdin=slave, stdout=slave, stderr=slave, env=env, cwd=HOME,
                            close_fds=True, start_new_session=True)
    os.close(slave)

    state = {"buf": "", "raw": "", "changed": time.time()}
    seen_lines = set()  # progress = a new line of text, not a spinner redrawing the same one
    typed = []  # everything the user sent: never shown back

    def redact(text):
        text = SECRET.sub("[hidden]", text)
        for t in typed:
            if len(t) >= 6:
                text = text.replace(t, "[hidden]")
        return text

    sent_url, sent_code, asked, last_tail, stalled = "", "", False, 0.0, False
    # Prompts this CLI should get Enter for automatically (registry "login_auto_enter"), each answered once.
    auto_enter = [re.compile(x, re.IGNORECASE) for x in entry.get("login_auto_enter", [])]
    auto_done = [0] * len(auto_enter)
    start, quit_sent_at = time.time(), None
    inputs = [master, sys.stdin]

    def take(data):
        raw = data.decode("utf-8", "replace")
        state["raw"] = (state["raw"] + raw)[-30000:]
        clean = plain(raw)
        state["buf"] = (state["buf"] + clean)[-30000:]
        for line in clean.split("\n"):
            norm = re.sub(r"[^A-Za-z0-9]", "", line)
            if len(norm) > 3 and norm not in seen_lines:
                seen_lines.add(norm)
                state["changed"] = time.time()

    def capture_token():
        if token_re:
            m = token_re.search(state["buf"])
            if m:
                save_token(entry["login_token_file"], m.group(0))
                state["buf"] = token_re.sub("[saved]", state["buf"])
                state["raw"] = token_re.sub("[saved]", state["raw"])

    while True:
        if time.time() - start > TIMEOUT_S:
            proc.kill()
            emit(event="failed", message="timed out after 10 minutes")
            return 1
        ready, _, _ = select.select(inputs, [], [], 0.5)
        if master in ready:
            try:
                data = os.read(master, 4096)
            except OSError:
                data = b""
            if data:
                take(data)
        if sys.stdin in ready:
            line = sys.stdin.readline()
            if line == "":          # the app closed its side: stop listening, don't spin
                inputs = [master]
            else:                   # an empty line means "press Enter"
                if line.strip():
                    typed.append(line.strip())
                os.write(master, (line.strip() + "\r").encode())

        capture_token()
        buf = state["buf"]
        urls = [u for u in OSC8.findall(state["raw"]) + URL.findall(buf)
                if urlparse(u).hostname not in ("localhost", "127.0.0.1")]  # skip only links that point at the phone
        if urls and urls[-1] != sent_url:
            sent_url = urls[-1]
            emit(event="url", url=sent_url)
        for k, rx in enumerate(auto_enter):
            hits = len(rx.findall(buf))
            if hits > auto_done[k]:
                auto_done[k] = hits
                os.write(master, b"\r")
        codes = DEVICE_CODE.findall(buf)
        if codes and codes[-1] != sent_code:
            sent_code = codes[-1]
            emit(event="code", code=sent_code)
        if sent_url and not asked and CODE_PROMPT.search(buf):
            asked = True
            emit(event="needs_code")
        if time.time() - last_tail > 2:
            last_tail = time.time()
            emit(event="tail", text=redact(buf[-300:]))
            write_log(model_id, redact(buf))
        if not stalled and proc.poll() is None and time.time() - state["changed"] > STALL_S:
            stalled = True
            emit(event="stalled", seconds=STALL_S)

        # Some CLIs stay open after signing in: type their quit command once signed in.
        if entry.get("login_quit") and quit_sent_at is None and signed_in(entry, env):
            os.write(master, (entry["login_quit"] + "\r").encode())
            quit_sent_at = time.time()
        if quit_sent_at and time.time() - quit_sent_at > 4 and proc.poll() is None:
            proc.terminate()

        if proc.poll() is not None:
            # Read whatever the login printed just before exiting (a token often comes last).
            while True:
                r, _, _ = select.select([master], [], [], 0.3)
                if not r:
                    break
                try:
                    data = os.read(master, 4096)
                except OSError:
                    break
                if not data:
                    break
                take(data)
            capture_token()
            write_log(model_id, redact(state["buf"]))
            if proc.returncode == 0 and entry.get("login_marker"):
                mark = os.path.expanduser(entry["login_marker"])
                os.makedirs(os.path.dirname(mark), exist_ok=True)
                open(mark, "w").close()
            if signed_in(entry, env):
                emit(event="done")
                return 0
            emit(event="tail", text=redact(state["buf"][-600:]))
            emit(event="failed", message=f"login ended (exit {proc.returncode}) without signing in")
            return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else ""))
