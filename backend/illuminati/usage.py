"""Plan and remaining limits per model, read only through each model's own official tool.

    python3 -m illuminati.usage claude codex antigravity     -> one JSON line per model

Output per model: {"model", "plan", "limits": [{"name", "left", "resets_at", "detail"}], "lines", "notes", "error", "source"}
  left       = percent left (0-100), or null when only text is known
  resets_at  = Unix seconds, or null
  lines      = the tool's own text rows, shown as they are when they can't be parsed into bars
  notes      = short plain sentences shown under the bars (free-key models: calls made here, published limits)

Never guesses: anything the tool doesn't report stays null. No sign-in token is read or sent by this code;
each tool uses its own sign-in. Called rarely (on open, after a debate, or on Refresh), never in a loop.
Standard library only.
"""
import json
import os
import pty
import re
import select
import subprocess
import sys
import time

ANSI = re.compile(r"\x1b\[[0-9;?<>=]*[ -/]*[@-~]|\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)|\x1b[()][A-Za-z0-9]|\x1b[=>]")
KEYRING = "/opt/illuminati/with-keyring"
HOME = os.path.expanduser("~")


def window_name(minutes):
    if not minutes:
        return "Limit"
    if minutes % 10080 == 0:
        return "Weekly limit" if minutes == 10080 else f"{minutes // 10080}-week limit"
    if minutes % 1440 == 0:
        return "Daily limit" if minutes == 1440 else f"{minutes // 1440}-day limit"
    if minutes % 60 == 0:
        return f"{minutes // 60}-hour limit"
    return f"{minutes}-minute limit"


def nice_plan(p):
    if not p:
        return None
    p = str(p).replace("_", " ").replace("-", " ").strip()
    known = {"plus": "Plus", "pro": "Pro", "free": "Free", "team": "Team", "business": "Business",
             "enterprise": "Enterprise", "edu": "Edu", "max": "Max", "prolite": "Pro Lite"}
    return known.get(p.lower(), p[:1].upper() + p[1:])


# ---------- Codex: official app-server JSON-RPC (account/read, account/rateLimits/read) ----------

def parse_codex(account, limits):
    out = {"plan": None, "limits": []}
    acc = (account or {}).get("account") or {}
    out["plan"] = nice_plan(acc.get("planType"))
    rl = limits or {}
    buckets = []
    by_id = rl.get("rateLimitsByLimitId") or {}
    if by_id:
        buckets = list(by_id.values())
    elif rl.get("rateLimits"):
        buckets = [rl["rateLimits"]]
    for b in buckets:
        if not isinstance(b, dict):
            continue
        out["plan"] = out["plan"] or nice_plan(b.get("planType"))
        label = b.get("limitName") or ""
        for key in ("primary", "secondary"):
            w = b.get(key)
            if not isinstance(w, dict) or not isinstance(w.get("usedPercent"), (int, float)):
                continue
            name = window_name(w.get("windowDurationMins"))
            if label and len(buckets) > 1:
                name = f"{label} · {name}"
            out["limits"].append({"name": name, "left": max(0, min(100, round(100 - w["usedPercent"]))),
                                  "resets_at": w.get("resetsAt"), "detail": ""})
    return out


def read_codex():
    p = subprocess.Popen(["codex", "app-server"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                         stderr=subprocess.DEVNULL, text=True, bufsize=1)

    def send(obj):
        p.stdin.write(json.dumps(obj) + "\n")
        p.stdin.flush()

    answers, deadline = {}, time.time() + 25
    try:
        send({"method": "initialize", "id": 1, "params": {
            "clientInfo": {"name": "illuminati", "title": "Illuminati", "version": "0.9"}}})
        sent_rest = False
        while time.time() < deadline and not {2, 3} <= set(answers):
            r, _, _ = select.select([p.stdout], [], [], 1)
            if not r:
                continue
            line = p.stdout.readline()
            if not line:
                break
            try:
                msg = json.loads(line)
            except ValueError:
                continue
            if "id" in msg and ("result" in msg or "error" in msg):
                answers[msg["id"]] = msg
                if msg["id"] == 1 and not sent_rest:
                    sent_rest = True
                    send({"method": "initialized"})
                    send({"method": "account/read", "id": 2, "params": {}})
                    send({"method": "account/rateLimits/read", "id": 3})
    finally:
        p.kill()
    if 1 not in answers:
        raise RuntimeError("Codex didn't answer")
    res = parse_codex((answers.get(2) or {}).get("result"), (answers.get(3) or {}).get("result"))
    err = (answers.get(3) or {}).get("error")
    if err and not res["limits"]:
        res["error"] = str(err.get("message", err))[:200]
    return res


# ---------- Antigravity: official `agy usage` ----------

PCT_LEFT = ("remainingPercent", "remaining_percent", "percentRemaining", "percent_remaining", "leftPercent")
FRACTION_LEFT = ("remainingFraction", "remaining_fraction")
PCT_USED = ("usedPercent", "used_percent", "utilization", "percentUsed")
NAME_KEYS = ("modelGroup", "model_group", "group", "groupName", "displayName", "label", "name", "model")
WINDOW_KEYS = ("window", "limitType", "limit_type", "period", "quotaType", "type", "limit")
RESET_KEYS = ("resetTime", "resetsAt", "resets_at", "reset_time", "resetAt", "reset")
PLAN_KEYS = ("plan", "planType", "plan_type", "tier", "userTier", "subscription", "subscriptionTier")


def to_epoch(v):
    if isinstance(v, (int, float)):
        return int(v / 1000) if v > 10_000_000_000 else int(v)
    if isinstance(v, str):
        try:
            from datetime import datetime
            return int(datetime.fromisoformat(v.replace("Z", "+00:00")).timestamp())
        except ValueError:
            return None
    return None


def tidy_label(name, window):
    """'Weekly Limit Remaining' + 'weekly' -> 'Weekly limit'; 'Five Hour Limit Remaining' + '5h' -> '5-hour limit'."""
    def norm(t):
        t = re.sub(r"(?i)\bremaining\b|\bquota\b", "", t.replace("_", " ")).strip(" ·-")
        t = re.sub(r"(?i)\bfive[ -]?hours?\b|\b5 ?h(ours?)?\b", "5-hour", t)
        t = re.sub(r"(?i)\b(seven[ -]?days?|7 ?d(ays?)?)\b", "weekly", t)
        t = re.sub(r"\s{2,}", " ", t).strip()
        return t[:1].upper() + t[1:].lower() if t else ""
    n, w = norm(name), norm(window).lower()
    if n and w and (w in n.lower() or w.split()[0] in n.lower()):
        w = ""
    if not n:
        n, w = w[:1].upper() + w[1:], ""
    label = " · ".join(x for x in (n, w) if x) or "Limit"
    if "limit" not in label.lower() and label.lower() in ("5-hour", "weekly", "daily"):
        label += " limit"
    return label


def parse_quota_json(doc):
    """Generic: any object that carries a percent left/used becomes a limit row, named from nearby keys."""
    out = {"plan": None, "limits": []}

    def walk(v, parent_name=""):
        if isinstance(v, dict):
            for k in PLAN_KEYS:
                if isinstance(v.get(k), str) and not out["plan"]:
                    out["plan"] = nice_plan(v[k])
            name = next((str(v[k]) for k in NAME_KEYS if isinstance(v.get(k), str)), parent_name)
            left = None
            for k in PCT_LEFT:
                if isinstance(v.get(k), (int, float)):
                    left = v[k]
            for k in FRACTION_LEFT:
                if isinstance(v.get(k), (int, float)):
                    left = v[k] * 100
            for k in PCT_USED:
                if left is None and isinstance(v.get(k), (int, float)):
                    left = 100 - v[k]
            if left is not None:
                window = next((str(v[k]) for k in WINDOW_KEYS if isinstance(v.get(k), str) and v.get(k) != name), "")
                label = tidy_label(name, window)
                reset = next((to_epoch(v[k]) for k in RESET_KEYS if k in v), None)
                out["limits"].append({"name": label, "left": max(0, min(100, round(left))), "resets_at": reset,
                                      "detail": ""})
            for k, x in v.items():
                walk(x, name)
        elif isinstance(v, list):
            for x in v:
                walk(x, parent_name)

    walk(doc)
    return out


def clean_lines(text, keep=lambda l: True, limit=14):
    lines = []
    for raw in ANSI.sub("", text).replace("\r", "\n").split("\n"):
        line = re.sub(r"[│┃┆┊╎║|]+", " ", raw)
        line = re.sub(r"[─━═┄┈╌]{2,}|[╭╮╰╯┌┐└┘├┤]", "", line)
        line = re.sub(r"\s{2,}", "  ", line).strip()
        if len(line) > 2 and keep(line) and line not in lines:
            lines.append(line[:120])
    return lines[:limit]


def read_antigravity():
    base = [KEYRING] if os.path.exists(KEYRING) else []
    p = subprocess.run(base + ["agy", "usage", "--json"], capture_output=True, text=True, timeout=60)
    if p.returncode == 0:
        try:
            res = parse_quota_json(json.loads(p.stdout))
            if res["limits"]:
                return res
        except ValueError:
            pass
    t = subprocess.run(base + ["agy", "usage"], capture_output=True, text=True, timeout=60)
    lines = clean_lines(t.stdout)
    if not lines:
        raise RuntimeError((t.stderr or p.stderr or "no output").strip()[-200:])
    plan = next((m.group(1) for l in lines for m in [re.search(r"(?i)plan[:\s]+([A-Za-z][\w ]{1,20})", l)] if m), None)
    return {"plan": nice_plan(plan), "limits": [], "lines": lines}


# ---------- Claude: Claude Code's own /usage and /status screens ----------

CLAUDE_DIR = os.path.join(HOME, ".illuminati", "usage-claude")
USAGE_LINE = re.compile(r"(?i)(\d{1,3})\s*%\s*(used|left|remaining)")


def prepare_claude():
    """First interactive start would show onboarding and a folder-trust question; answer them in config."""
    os.makedirs(CLAUDE_DIR, exist_ok=True)
    path = os.path.join(HOME, ".claude.json")
    try:
        with open(path) as f:
            cfg = json.load(f)
    except (OSError, ValueError):
        cfg = {}
    cfg.setdefault("hasCompletedOnboarding", True)
    cfg.setdefault("theme", "dark")
    cfg.setdefault("projects", {}).setdefault(CLAUDE_DIR, {})["hasTrustDialogAccepted"] = True
    with open(path, "w") as f:
        json.dump(cfg, f)


def pty_session(argv, steps, cwd, total=30):
    """Runs an interactive CLI in a terminal, typing each (delay, keys) step; returns all screen text."""
    pid, fd = pty.fork()
    if pid == 0:
        os.chdir(cwd)
        os.environ["TERM"] = "xterm-256color"
        os.environ["COLUMNS"], os.environ["LINES"] = "110", "50"
        os.execvp(argv[0], argv)
    buf, start, i = b"", time.time(), 0
    next_at = start + steps[0][0] if steps else None
    try:
        while time.time() - start < total:
            r, _, _ = select.select([fd], [], [], 0.2)
            if r:
                try:
                    chunk = os.read(fd, 65536)
                except OSError:
                    break
                if not chunk:
                    break
                buf += chunk
            if next_at and time.time() >= next_at:
                os.write(fd, steps[i][1].encode())
                i += 1
                next_at = time.time() + steps[i][0] if i < len(steps) else None
                if next_at is None:
                    total = min(total, time.time() - start + 6)
    finally:
        try:
            os.kill(pid, 9)
            os.waitpid(pid, 0)
        except OSError:
            pass
    return buf.decode("utf-8", "replace")


CLAUDE_STEPS = [(5, "/status"), (1.2, "\r"), (4, "\x1b"), (1.5, "/usage"), (1.2, "\r"), (5, "\x1b"),
                (1.5, "/exit"), (1.2, "\r")]


def parse_claude_screen(text):
    out = {"plan": None, "limits": [], "lines": []}
    lines = clean_lines(text, limit=200)
    m = next((re.search(r"(?i)\bclaude\s+(max|pro|team|enterprise|free)\b", l) for l in lines
              if re.search(r"(?i)\bclaude\s+(max|pro|team|enterprise|free)\b", l)), None)
    if m:
        out["plan"] = nice_plan(m.group(1))
    for k, l in enumerate(lines):
        u = USAGE_LINE.search(l)
        if not u:
            continue
        pct = int(u.group(1))
        left = 100 - pct if u.group(2).lower() == "used" else pct
        label = re.sub(r"[█▉▊▋▌▍▎▏░▒▓■□]+", "", l[:u.start()]).strip(" :·-") or \
            (re.sub(r"[█▉▊▋▌▍▎▏░▒▓■□]+", "", lines[k - 1]).strip(" :·-") if k else "")
        reset = next((r for r in lines[k:k + 3] if re.search(r"(?i)reset", r)), "")
        out["limits"].append({"name": (label or "Limit")[:60], "left": max(0, min(100, left)), "resets_at": None,
                              "detail": re.sub(r"(?i).*?(resets?)", r"\1", reset).strip()[:60] if reset else ""})
    if not out["limits"]:
        out["lines"] = [l for l in lines if re.search(r"(?i)usage|limit|session|week|reset|%", l)][:10]
    return out


def read_claude():
    prepare_claude()
    # Each command is typed, then Enter is sent separately after a pause: text and Enter written together
    # look like a paste to Claude Code, the Enter doesn't submit, and the text could reach the model.
    screen = pty_session(["claude"], CLAUDE_STEPS, CLAUDE_DIR, total=34)
    res = parse_claude_screen(screen)
    if not res["limits"] and not res["lines"]:
        raise RuntimeError("Claude Code didn't show its usage screen")
    return res


MONTHS = {m: i for i, m in enumerate(("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"), 1)}
RESET_AT = re.compile(r"(?i)resets?\s+(?:on\s+|at\s+)?(?:(?P<mon>[a-z]{3})[a-z]*\.?\s+(?P<day>\d{1,2}),?\s*(?:at\s+)?)?"
                      r"(?P<h>\d{1,2})(?::(?P<m>\d{2}))?\s*(?P<ap>am|pm)?\s*(?:\((?P<tz>[^)]+)\))?")


def parse_reset(detail, now=None):
    """'Resets 1:20pm (UTC)' or 'Resets Dec 27, 7am (UTC)' -> Unix seconds of the next such moment, else None."""
    from datetime import datetime, timedelta, timezone
    m = RESET_AT.search(detail or "")
    if not m:
        return None
    tzname = (m.group("tz") or "UTC").strip()
    try:
        if tzname.upper() in ("UTC", "GMT", "Z"):
            tz = timezone.utc
        else:
            from zoneinfo import ZoneInfo
            tz = ZoneInfo(tzname)
    except Exception:
        return None
    h, mi = int(m.group("h")), int(m.group("m") or 0)
    ap = (m.group("ap") or "").lower()
    if ap == "pm" and h < 12:
        h += 12
    if ap == "am" and h == 12:
        h = 0
    if h > 23 or mi > 59:
        return None
    now_dt = datetime.fromtimestamp(now if now is not None else time.time(), tz)
    if m.group("mon"):
        mon = MONTHS.get(m.group("mon").lower()[:3])
        if not mon:
            return None
        try:
            at = now_dt.replace(month=mon, day=int(m.group("day")), hour=h, minute=mi, second=0, microsecond=0)
        except ValueError:
            return None
        if at < now_dt - timedelta(hours=12):
            at = at.replace(year=at.year + 1)
    else:
        at = now_dt.replace(hour=h, minute=mi, second=0, microsecond=0)
        if at <= now_dt:
            at += timedelta(days=1)
    return int(at.timestamp())


WINDOW_ORDER = (("5-hour", 0), ("session", 0), ("daily", 1), ("day", 1), ("week", 2), ("month", 3))


def tidy_limits(limits, now=None):
    """Same names and order for every model: 5-hour first, then daily, weekly; a reset time where only text had it.
    'Current session' -> '5-hour limit', 'Current week (all models)' -> 'Weekly limit', '(Opus)' -> 'Weekly · Opus'."""
    out = []
    for l in limits:
        l = dict(l)
        name = l.get("name") or "Limit"
        quals = []  # what the limit is for (a model group, "Opus"), kept after the window
        m = re.search(r"\(([^)]+)\)", name)
        if m and "all" not in m.group(1).lower():
            quals.append(m.group(1).strip())
        window = ""
        for part in re.sub(r"\([^)]*\)", "", name).split("·"):
            low = part.strip().lower()
            if re.search(r"session|5-hour|five[- ]hour|\b5 ?h\b", low):
                window = "5-hour"
            elif "week" in low:
                window = "Weekly"
            elif re.search(r"\bday\b|daily", low):
                window = "Daily"
            elif part.strip():
                quals.insert(0, part.strip())
        if window:
            l["name"] = window + (" · " + " · ".join(quals) if quals else " limit")
        if l.get("resets_at") is None and l.get("detail"):
            at = parse_reset(l["detail"], now)
            if at:
                l["resets_at"], l["detail"] = at, ""
        out.append(l)
    rank = lambda l: next((r for k, r in WINDOW_ORDER if k in l["name"].lower()), 9)
    return sorted(out, key=rank)


READERS = {"codex": (read_codex, "Codex app-server"), "antigravity": (read_antigravity, "agy usage"),
           "claude": (read_claude, "Claude Code /usage")}


# ---------- free-key models (illuminati.freeapi): the provider's own numbers, plus calls counted here ----------

REGISTRY = os.environ.get("ILLUMINATI_REGISTRY", "/opt/illuminati/models.json")


def parse_duration(text):
    """Groq-style reset '2m59.56s' / '7.66s' / '1h2m' -> seconds, else None."""
    if not text:
        return None
    text = str(text).strip()
    try:
        return float(text)
    except ValueError:
        pass
    parts = re.findall(r"(\d+(?:\.\d+)?)(ms|h|m|s)", text)
    if not parts or "".join(a + b for a, b in parts) != text:
        return None
    mult = {"h": 3600, "m": 60, "s": 1, "ms": 0.001}
    return sum(float(a) * mult[b] for a, b in parts)


def free_limits(entry, state, key_info=None, now=None):
    """Rows for a free-key model. Only numbers the provider sent; the call count is what this phone made."""
    now = now or time.time()
    out = {"plan": "Free key", "limits": [], "notes": []}
    info = (key_info or {}).get("free_model_daily_requests") if isinstance(key_info, dict) else None
    if isinstance(info, dict) and isinstance(info.get("limit"), (int, float)) and info["limit"] > 0:
        left = info.get("remaining")
        if not isinstance(left, (int, float)):
            left = info["limit"] - (info.get("used") or 0)
        out["limits"].append({"name": "Daily limit", "left": round(max(0, min(100, 100 * left / info["limit"])), 1),
                              "resets_at": None, "detail": f"{int(left)} of {int(info['limit'])} free requests left"})
    h = (state or {}).get("headers") or {}
    try:
        limit, left = float(h["x-ratelimit-limit-requests"]), float(h["x-ratelimit-remaining-requests"])
    except (KeyError, ValueError, TypeError):
        limit = left = None
    if not out["limits"] and limit and limit > 0:
        at = state.get("headers_at") or now
        wait = parse_duration(h.get("x-ratelimit-reset-requests"))
        resets = int(at + wait) if wait is not None else None
        if resets and resets <= now:  # the window has started again since the last call
            out["limits"].append({"name": entry.get("limit_window") or "Request limit", "left": 100.0,
                                  "resets_at": None, "detail": "full again since your last call"})
        else:
            out["limits"].append({"name": entry.get("limit_window") or "Request limit",
                                  "left": round(max(0, min(100, 100 * left / limit)), 1), "resets_at": resets,
                                  "detail": f"{int(left)} of {int(limit)} requests left at your last call"})
    calls = [t for t in (state or {}).get("calls", []) if isinstance(t, (int, float)) and now - t < 86400]
    out["notes"].append(f"{len(calls)} request{'s' if len(calls) != 1 else ''} in the last 24 hours from this phone")
    if entry.get("free_limits"):
        out["notes"].append(str(entry["free_limits"])[:160])
    return out


def free_args(entry):
    """(base, key name) when the model runs through freeapi.py, else None. Read from its own command."""
    cmd = entry.get("command") or []
    if not any(str(a).endswith("freeapi.py") for a in cmd):
        return None
    opt = lambda k: cmd[cmd.index(k) + 1] if k in cmd and cmd.index(k) + 1 < len(cmd) else ""
    return (opt("--base"), opt("--key")) if opt("--key") else None


def read_free(entry):
    from . import freeapi
    base, name = free_args(entry)
    try:
        with open(freeapi.state_path(name), encoding="utf-8") as f:
            state = json.load(f)
    except (OSError, ValueError):
        state = {}
    key_info = None
    base = freeapi.check_base(base)
    if "openrouter.ai" in base:  # OpenRouter reports the free-model quota itself; this call uses none of it
        doc, _ = freeapi.request(base + "/key", freeapi.read_key(name))
        key_info = doc.get("data") if isinstance(doc, dict) else None
    return free_limits(entry, state, key_info)


def registry():
    try:
        with open(REGISTRY, encoding="utf-8") as f:
            return {m["id"]: m for m in json.load(f)["models"]}
    except (OSError, ValueError, KeyError):
        return {}


def main(ids):
    reg = registry()
    for mid in ids:
        out = {"model": mid, "plan": None, "limits": [], "lines": [], "error": None}
        reader = READERS.get(mid)
        entry = reg.get(mid) or {}
        if not reader and free_args(entry):
            reader = (lambda e=entry: read_free(e), "the provider's own numbers")
        if not reader:
            out["error"] = "This model has no usage reader yet."
        else:
            out["source"] = reader[1]
            try:
                out.update(reader[0]())
                out["limits"] = tidy_limits(out.get("limits") or [])
            except Exception as e:  # reported per model, others still run
                out["error"] = str(e)[:240]
        out["checked_at"] = int(time.time())
        print(json.dumps(out), flush=True)


if __name__ == "__main__":
    main(sys.argv[1:])
