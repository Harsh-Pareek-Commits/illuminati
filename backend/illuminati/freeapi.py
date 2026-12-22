"""Free-tier text models over an OpenAI-compatible chat API (Gemini API, OpenRouter free models, Groq...).

Runs inside the app's runtime, standard library only. Two commands:

    python3 freeapi.py ask --base URL --model ID --key NAME [--image FILE]...   prompt on stdin, JSON out
    python3 freeapi.py key --base URL --key NAME --page URL        asks for a free key, checks it, saves it 0600

The model only gets text and gives text back: it has no tools, no files and no shell, so it can't act on the
phone. The key lives in ~/.config/illuminati/keys/NAME (0600) and is never printed; error text is cleaned of it.
After each answer the provider's rate-limit headers (if any) and the time of the call are saved in
~/.illuminati/freeapi/NAME.json for the Usage screen. No spend: these are free tiers with no billing set up.
"""
import argparse
import base64
import getpass
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

HOME = os.path.expanduser("~")
KEY_DIR = os.path.join(HOME, ".config", "illuminati", "keys")
STATE_DIR = os.path.join(HOME, ".illuminati", "freeapi")
NAME_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,31}$")
TIMEOUT_S = 300
DAY_S = 86400
LIMIT_HEADERS = ("x-ratelimit-limit-requests", "x-ratelimit-remaining-requests", "x-ratelimit-reset-requests",
                 "x-ratelimit-limit-tokens", "x-ratelimit-remaining-tokens", "x-ratelimit-reset-tokens",
                 "retry-after")


class ApiError(Exception):
    pass


def key_path(name):
    if not NAME_RE.match(name or ""):
        raise ApiError("bad key name")
    return os.path.join(KEY_DIR, name)


def state_path(name):
    return os.path.join(STATE_DIR, name + ".json")


def read_key(name):
    try:
        with open(key_path(name), encoding="utf-8") as f:
            key = f.read().strip()
    except OSError:
        key = ""
    if not key:
        raise ApiError("not signed in: no key saved. Open Settings and sign in to add your free key.")
    return key


def save_key(name, key):
    os.makedirs(KEY_DIR, mode=0o700, exist_ok=True)
    path = key_path(name)
    tmp = path + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write(key)
    os.chmod(tmp, 0o600)
    os.replace(tmp, path)


def clean(text, key):
    text = str(text)
    if key:
        text = text.replace(key, "[hidden]")
    return text[-400:]


def check_base(base):
    """Only https, so the key never travels in the clear."""
    if not re.match(r"^https://[A-Za-z0-9.-]+(:\d+)?(/[^\s]*)?$", base or ""):
        raise ApiError("the address must start with https://")
    return base.rstrip("/")


def request(url, key, body=None, opener=urllib.request.urlopen):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method="POST" if data else "GET", headers={
        "Authorization": "Bearer " + key, "Content-Type": "application/json", "User-Agent": "illuminati",
        "X-Title": "Illuminati"})
    try:
        with opener(req, timeout=TIMEOUT_S) as r:
            headers = {k.lower(): v for k, v in r.headers.items()}
            return json.loads(r.read().decode("utf-8", "replace") or "{}"), headers
    except urllib.error.HTTPError as e:
        try:
            detail = e.read().decode("utf-8", "replace")
        except Exception:
            detail = ""
        headers = {k.lower(): v for k, v in (e.headers or {}).items()}
        kind = {401: "unauthorized", 403: "unauthorized", 429: "rate limit"}.get(e.code, "error")
        err = ApiError(f"{kind} (HTTP {e.code}): {clean(detail, key)}")
        err.headers = headers
        raise err from None
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        raise ApiError(f"network error: {clean(getattr(e, 'reason', e), key)}") from None


def answer_text(doc):
    try:
        msg = doc["choices"][0]["message"]
    except (KeyError, IndexError, TypeError):
        raise ApiError("the reply had no answer") from None
    content = msg.get("content")
    if isinstance(content, list):  # some providers send parts
        content = "".join(p.get("text", "") for p in content if isinstance(p, dict))
    if not isinstance(content, str) or not content.strip():
        raise ApiError("empty answer")
    return content


def record(name, headers, now=None):
    """Saves the limit headers and the call times of the last day, for the Usage screen."""
    now = now or time.time()
    path = state_path(name)
    try:
        with open(path, encoding="utf-8") as f:
            st = json.load(f)
    except (OSError, ValueError):
        st = {}
    calls = [t for t in st.get("calls", []) if isinstance(t, (int, float)) and now - t < DAY_S]
    calls.append(int(now))
    st = {"calls": calls[-2000:], "headers": {k: headers[k] for k in LIMIT_HEADERS if k in (headers or {})},
          "headers_at": int(now) if headers else st.get("headers_at")}
    os.makedirs(STATE_DIR, exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(st, f)
    os.replace(tmp, path)


IMAGE_MAX_BYTES = 5 * 1024 * 1024
IMAGE_TYPES = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".webp": "image/webp"}


def image_part(path):
    """A picture as an inline data URL (OpenAI-compatible vision format)."""
    ext = os.path.splitext(path)[1].lower()
    if ext not in IMAGE_TYPES:
        raise ApiError(f"not a picture: {os.path.basename(path)}")
    if os.path.getsize(path) > IMAGE_MAX_BYTES:
        raise ApiError(f"picture too large: {os.path.basename(path)}")
    with open(path, "rb") as f:
        data = base64.b64encode(f.read()).decode()
    return {"type": "image_url", "image_url": {"url": f"data:{IMAGE_TYPES[ext]};base64,{data}"}}


def ask(base, model, name, prompt, opener=urllib.request.urlopen, images=()):
    key = read_key(name)
    content = prompt if not images else [{"type": "text", "text": prompt}] + [image_part(p) for p in images[:6]]
    body = {"model": model, "messages": [{"role": "user", "content": content}]}  # no tools, ever
    try:
        doc, headers = request(check_base(base) + "/chat/completions", key, body, opener)
    except ApiError as e:
        if getattr(e, "headers", None):
            record(name, e.headers)
        raise
    record(name, headers)
    text = answer_text(doc)
    usage = doc.get("usage") or {}
    return {"type": "result", "is_error": False, "result": text,
            "usage": {"input_tokens": usage.get("prompt_tokens", 0),
                      "output_tokens": usage.get("completion_tokens", 0)}}


def add_key(base, name, page, read=getpass.getpass, opener=urllib.request.urlopen, out=print):
    """Shows where to get a free key, reads it without echo, checks it with a call that uses no quota, saves it."""
    base = check_base(base)
    out("Get a free key here (no card needed): " + page, flush=True)
    out("Copy the key, come back and paste the code below.", flush=True)
    key = (read("Key: ") or "").strip()
    if not re.match(r"^[\x21-\x7e]{16,300}$", key):
        out("That doesn't look like a key. Nothing was saved.", flush=True)
        return 1
    try:
        request(base + "/models", key, None, opener)
    except ApiError as e:
        out("The key didn't work: " + clean(e, key) + ". Nothing was saved.", flush=True)
        return 1
    save_key(name, key)
    out("Key checked and saved on this phone.", flush=True)
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(prog="freeapi")
    ap.add_argument("cmd", choices=["ask", "key"])
    ap.add_argument("--base", required=True)
    ap.add_argument("--key", required=True, help="name of the saved key")
    ap.add_argument("--model")
    ap.add_argument("--page", default="")
    ap.add_argument("--image", action="append", default=[], help="a picture to send with the prompt")
    a = ap.parse_args(argv)
    try:
        if a.cmd == "key":
            return add_key(a.base, a.key, a.page)
        if not a.model:
            raise ApiError("no model given")
        prompt = sys.stdin.read()
        if not prompt.strip():
            raise ApiError("empty prompt")
        print(json.dumps(ask(a.base, a.model, a.key, prompt, images=a.image)), flush=True)
        return 0
    except ApiError as e:
        print(str(e), file=sys.stderr, flush=True)
        return 1


if __name__ == "__main__":
    sys.exit(main())
