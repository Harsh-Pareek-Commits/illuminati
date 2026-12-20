"""Free-key models: the small OpenAI-compatible client, their usage rows, and code privacy. No network calls."""
import io
import json
import os
import stat
import subprocess
import sys
import urllib.error

import pytest

from illuminati import engine as E
from illuminati import freeapi as F
from illuminati import usage as U

from test_engine import BACKEND, FAKE

KEY = "test-key-not-real-0123456789abcdef"


class Reply:
    def __init__(self, body, headers=None):
        self.body, self.headers = json.dumps(body).encode(), headers or {}

    def read(self):
        return self.body

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


@pytest.fixture
def home(tmp_path, monkeypatch):
    monkeypatch.setattr(F, "KEY_DIR", str(tmp_path / "keys"))
    monkeypatch.setattr(F, "STATE_DIR", str(tmp_path / "state"))
    return tmp_path


def test_key_is_checked_then_saved_private(home):
    seen = []

    def opener(req, timeout):
        seen.append((req.full_url, req.get_method(), req.headers.get("Authorization")))
        return Reply({"data": []})

    out = []
    rc = F.add_key("https://api.example.com/v1/", "ex", "https://example.com/keys", read=lambda p: KEY,
                   opener=opener, out=lambda *a, **k: out.append(a[0]))
    assert rc == 0
    assert seen == [("https://api.example.com/v1/models", "GET", "Bearer " + KEY)]  # uses no quota
    path = os.path.join(F.KEY_DIR, "ex")
    assert open(path).read() == KEY and stat.S_IMODE(os.stat(path).st_mode) == 0o600
    assert not any(KEY in line for line in out)  # never shown


def test_bad_key_is_not_saved_and_not_echoed(home):
    def opener(req, timeout):
        raise urllib.error.HTTPError(req.full_url, 401, "no", {}, io.BytesIO(f"API key not valid: {KEY}".encode()))

    out = []
    rc = F.add_key("https://api.example.com/v1", "ex", "", read=lambda p: KEY, opener=opener,
                   out=lambda *a, **k: out.append(a[0]))
    assert rc == 1 and not os.path.exists(os.path.join(F.KEY_DIR, "ex"))
    assert any("[hidden]" in line for line in out) and not any(KEY in line for line in out)


def test_only_https_and_safe_key_names(home):
    with pytest.raises(F.ApiError):
        F.check_base("http://api.example.com/v1")
    with pytest.raises(F.ApiError):
        F.key_path("../../etc/passwd")


def test_ask_sends_no_tools_and_records_limits(home):
    F.save_key("ex", KEY)
    bodies = []

    def opener(req, timeout):
        bodies.append(json.loads(req.data))
        return Reply({"choices": [{"message": {"content": "Plan v1"}}], "usage": {"prompt_tokens": 9,
                     "completion_tokens": 3}}, {"x-ratelimit-limit-requests": "100",
                                                "x-ratelimit-remaining-requests": "97",
                                                "x-ratelimit-reset-requests": "2m30s", "set-cookie": "x"})

    out = F.ask("https://api.example.com/v1", "m-1", "ex", "hello", opener)
    assert out["result"] == "Plan v1" and out["usage"] == {"input_tokens": 9, "output_tokens": 3}
    assert bodies == [{"model": "m-1", "messages": [{"role": "user", "content": "hello"}]}]
    assert E.extract_text(json.dumps(out)) == "Plan v1" and E.read_usage(json.dumps(out))["input"] == 9
    st = json.load(open(F.state_path("ex")))
    assert st["headers"]["x-ratelimit-remaining-requests"] == "97" and "set-cookie" not in st["headers"]
    assert len(st["calls"]) == 1


def test_rate_limit_error_is_classified_as_quota(home):
    F.save_key("ex", KEY)

    def opener(req, timeout):
        raise urllib.error.HTTPError(req.full_url, 429, "slow", {"retry-after": "30"}, io.BytesIO(b"{}"))

    with pytest.raises(F.ApiError) as e:
        F.ask("https://api.example.com/v1", "m", "ex", "hi", opener)
    assert "rate limit" in str(e.value)


def test_no_key_reads_as_signed_out(home):
    with pytest.raises(F.ApiError) as e:
        F.ask("https://api.example.com/v1", "m", "missing", "hi")
    assert "not signed in" in str(e.value)


def test_free_usage_rows():
    now = 1_000_000
    groq = {"limit_window": "Daily limit", "free_limits": "about 100 a day"}
    st = {"headers": {"x-ratelimit-limit-requests": "100", "x-ratelimit-remaining-requests": "25",
                      "x-ratelimit-reset-requests": "1h"}, "headers_at": now - 60, "calls": [now - 10, now - 90000]}
    r = U.free_limits(groq, st, now=now)
    assert r["limits"] == [{"name": "Daily limit", "left": 25.0, "resets_at": now - 60 + 3600,
                            "detail": "25 of 100 requests left at your last call"}]
    assert r["notes"] == ["1 request in the last 24 hours from this phone", "about 100 a day"]
    later = U.free_limits(groq, st, now=now + 7200)
    assert later["limits"][0]["left"] == 100.0  # its window started again since that call
    orr = U.free_limits({}, {}, {"free_model_daily_requests": {"used": 10, "limit": 50, "remaining": 40}}, now=now)
    assert orr["limits"][0]["left"] == 80.0 and "40 of 50" in orr["limits"][0]["detail"]
    assert U.free_limits({}, {}, now=now)["limits"] == []  # nothing reported, nothing guessed
    assert U.parse_duration("2m59.5s") == 179.5 and U.parse_duration("soon") is None


def test_usage_finds_free_models_from_their_command():
    e = {"command": ["python3", "/opt/illuminati/illuminati/freeapi.py", "ask", "--base", "https://x.dev/v1",
                     "--model", "m", "--key", "x-free"]}
    assert U.free_args(e) == ("https://x.dev/v1", "x-free")
    assert U.free_args({"command": ["codex", "exec"]}) is None


def test_presets_are_free_text_only_and_private_by_default():
    reg = json.load(open(BACKEND / "illuminati/presets/models.json"))["models"]
    free = [m for m in reg if U.free_args(m)]
    assert {m["id"] for m in free} == {"gemini-free", "openrouter-free", "groq-free"}
    for m in free:
        assert m["cost"] == "free" and m["shares_prompts"] is True and m["prompt_via"] == "stdin"
        assert all(a.startswith("https://") for a in m["command"] if "://" in a)
        assert U.free_args(m)[1] == m["id"] and m["id"] in " ".join(m["login_check"])


def test_code_stays_away_from_prompt_sharing_models():
    reg = {"a": {}, "f": {"shares_prompts": True}, "g": {"shares_prompts": True, "code_ok": True}}
    assert E.keep_code_private({"task": "x"}, reg, ["a", "f", "g"]) == (["a", "f", "g"], [])
    assert E.keep_code_private({"repo": "/r"}, reg, ["a", "f", "g"]) == (["a", "g"], ["f"])


def run_engine(tmp_path, req, extra):
    reg = {"models": [{"id": i, "name": i.upper(), "command": [str(FAKE), i, "-p"], **extra.get(i, {})}
                      for i in ("a", "b", "c")]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    home = tmp_path / "home"
    (home / ".illuminati").mkdir(parents=True)
    (home / ".illuminati/capabilities.json").write_text(json.dumps({i: {"enabled": True} for i in "abc"}))
    env = {"HOME": str(home), "PATH": os.environ["PATH"], "ILLUMINATI_REGISTRY": str(tmp_path / "reg.json"),
           "PYTHONPATH": str(BACKEND)}
    out = subprocess.run([sys.executable, "-m", "illuminati.engine"], input=json.dumps(req), env=env,
                         capture_output=True, text=True, check=True, timeout=60).stdout
    return [json.loads(line) for line in out.splitlines()]


def test_code_chat_leaves_out_free_key_model(tmp_path):
    ev = run_engine(tmp_path, {"task": "review", "architect": "a", "repo": str(tmp_path / "norepo")},
                    {"c": {"shares_prompts": True}})
    roles = next(e for e in ev if e.get("event") == "roles")
    assert "c" not in [roles["architect"]] + roles["critics"]
    assert any(e.get("event") == "note" and "doesn't see your code" in e.get("text", "") for e in ev)


def test_mention_of_free_key_model_in_code_chat_explains_why(tmp_path):
    ev = run_engine(tmp_path, {"task": "hi", "direct": ["c"], "repo": str(tmp_path / "norepo")},
                    {"c": {"shares_prompts": True}})
    assert any(e.get("event") == "note" and "can't see this project's code" in e.get("text", "") for e in ev)
    assert not any("hasn't passed the safety tests" in e.get("text", "") for e in ev)
    assert ev[-1]["state"] == "FAILED"


def test_sign_in_notes_say_what_each_free_option_needs():
    reg = {m["id"]: m for m in json.load(open(BACKEND / "illuminati/presets/models.json"))["models"]}
    assert "Pro, Max or Ultra" in reg["claude"]["sign_in_note"] and "Choose a plan" in reg["claude"]["sign_in_note"]
    assert "Plus" in reg["codex"]["sign_in_note"]
    for i in ("gemini-free", "openrouter-free", "groq-free"):
        assert "key" in reg[i]["sign_in_note"]


def test_sign_in_log_keeps_spaces_drawn_with_cursor_moves():
    import importlib.util
    path = BACKEND.parent / "android/spike/app/src/main/assets/login_helper.py"
    spec = importlib.util.spec_from_file_location("login_helper_asset", path)
    lh = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(lh)
    raw = "\x1b[1mClaude\x1b[1Csubscription\x1b[Crequired.\x1b[3COpening\x1b[0m"
    assert lh.plain(raw) == "Claude subscription required.   Opening"
