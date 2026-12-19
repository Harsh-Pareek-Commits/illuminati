"""Sign-in helper. Runs inside the app's Debian runtime, standard library only.

Usage: python3 login_helper.py <claude|codex|gemini>
Runs that CLI's own login in a hidden pseudo-terminal and talks to the app over
stdin/stdout (no network port). Writes one JSON object per line:
  {"event": "url", "url": "..."}          open this in the browser
  {"event": "code", "code": "ABCD-1234"}  show this device code
  {"event": "needs_code"}                 ask the user to paste the code from the browser
  {"event": "tail", "text": "..."}        last output, secrets hidden (for diagnosis)
  {"event": "done"} / {"event": "failed", "message": "..."}
A line on stdin is typed into the login (the pasted code). Credentials are never printed.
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

HOME = os.path.expanduser("~")
CLAUDE_TOKEN = os.path.join(HOME, ".config/illuminati/claude_token")
TIMEOUT_S = 600

COMMANDS = {
    "claude": ["claude", "setup-token"],
    # Browser sign-in: the browser returns to Codex's own listener on this phone (localhost:1455).
    # No ChatGPT "device code" setting needed.
    "codex": ["codex", "login"],
    "gemini": ["gemini"],
}
ANSI = re.compile(r"\x1b\[[0-9;?<>=]*[ -/]*[@-~]|\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)|\x1b[()][A-Za-z0-9]|\x1b[=>]|\r")
URL = re.compile(r"https://[^\s\"'<>\x1b\x07]+")
OSC8 = re.compile(r"\x1b\]8;[^;]*;(https://[^\x07\x1b]+)(?:\x07|\x1b\\)")
DEVICE_CODE = re.compile(r"\b[A-Z0-9]{4,5}-[A-Z0-9]{4,5}\b")
CLAUDE_OAUTH = re.compile(r"sk-ant-oat[0-9A-Za-z_\-]{20,}")
SECRET = re.compile(r"sk-ant-[0-9A-Za-z_\-]+|eyJ[0-9A-Za-z_\-.]{20,}|ya29\.[0-9A-Za-z_\-.]+|1//[0-9A-Za-z_\-]{20,}")
CODE_PROMPT = re.compile(r"(paste|enter).{0,40}code|authorization code", re.IGNORECASE)


def emit(**obj):
    sys.stdout.write(json.dumps(obj) + "\n")
    sys.stdout.flush()


def signed_in(cli):
    if cli == "claude":
        return os.path.exists(CLAUDE_TOKEN) and os.path.getsize(CLAUDE_TOKEN) > 0
    if cli == "codex":
        r = subprocess.run(["codex", "login", "status"], capture_output=True, text=True)
        return "chatgpt" in (r.stdout + r.stderr).lower()
    return os.path.exists(os.path.join(HOME, ".gemini/oauth_creds.json"))


def save_claude_token(token):
    os.makedirs(os.path.dirname(CLAUDE_TOKEN), mode=0o700, exist_ok=True)
    fd = os.open(CLAUDE_TOKEN, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(token)


def prepare_gemini():
    path = os.path.join(HOME, ".gemini/settings.json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    try:
        with open(path) as f:
            data = json.load(f)
    except Exception:
        data = {}
    data.setdefault("security", {}).setdefault("auth", {})["selectedType"] = "oauth-personal"
    data.setdefault("general", {})["disableAutoUpdate"] = True
    with open(path, "w") as f:
        json.dump(data, f, indent=2)


def main(cli):
    if cli not in COMMANDS:
        emit(event="failed", message=f"unknown model {cli}")
        return 2
    if cli == "gemini":
        prepare_gemini()
    env = dict(os.environ, NO_BROWSER="true", BROWSER="echo", TERM="xterm-256color", COLUMNS="1000")
    master, slave = pty.openpty()
    fcntl.ioctl(slave, termios.TIOCSWINSZ, struct.pack("HHHH", 60, 1000, 0, 0))  # wide: no URL wrapping
    proc = subprocess.Popen(COMMANDS[cli], stdin=slave, stdout=slave, stderr=slave, env=env, cwd=HOME,
                            close_fds=True, start_new_session=True)
    os.close(slave)

    buf, sent_url, sent_code, asked, last_tail = "", "", "", False, 0.0
    raw_buf = ""  # undecorated output, to find hidden terminal hyperlinks (OSC 8) even across reads
    start = time.time()
    quit_sent_at = None
    inputs = [master, sys.stdin]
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
                raw = data.decode("utf-8", "replace")
                raw_buf = (raw_buf + raw)[-30000:]
                buf = (buf + ANSI.sub("", raw))[-30000:]
        if sys.stdin in ready:
            line = sys.stdin.readline()
            if line == "":          # the app closed its side: stop listening, don't spin
                inputs = [master]
            else:  # an empty line from the app means "press Enter"
                os.write(master, (line.strip() + "\r").encode())

        if cli == "claude":
            m = CLAUDE_OAUTH.search(buf)
            if m:
                save_claude_token(m.group(0))
                buf = CLAUDE_OAUTH.sub("[saved]", buf)
        urls = [u for u in OSC8.findall(raw_buf) + URL.findall(buf) if "localhost" not in u]
        if urls and urls[-1] != sent_url:
            sent_url = urls[-1]
            emit(event="url", url=sent_url)
        if cli == "codex":
            codes = DEVICE_CODE.findall(buf)
            if codes and codes[-1] != sent_code:
                sent_code = codes[-1]
                emit(event="code", code=sent_code)
        if cli in ("claude", "gemini") and sent_url and not asked and CODE_PROMPT.search(buf):
            asked = True
            emit(event="needs_code")
        if time.time() - last_tail > 2:
            last_tail = time.time()
            emit(event="tail", text=SECRET.sub("[hidden]", buf[-300:]))

        # Gemini stays in its chat screen after signing in: leave it once the credentials exist.
        if cli == "gemini" and quit_sent_at is None and signed_in("gemini"):
            os.write(master, b"/quit\r")
            quit_sent_at = time.time()
        if quit_sent_at and time.time() - quit_sent_at > 4 and proc.poll() is None:
            proc.terminate()

        if proc.poll() is not None:
            # Read whatever the login printed just before exiting (the Claude token comes last).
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
                buf = (buf + ANSI.sub("", data.decode("utf-8", "replace")))[-30000:]
            if cli == "claude":
                m = CLAUDE_OAUTH.search(buf)
                if m:
                    save_claude_token(m.group(0))
                    buf = CLAUDE_OAUTH.sub("[saved]", buf)
            if signed_in(cli):
                emit(event="done")
                return 0
            emit(event="tail", text=SECRET.sub("[hidden]", buf[-600:]))
            emit(event="failed", message=f"login ended (exit {proc.returncode}) without signing in")
            return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else ""))
