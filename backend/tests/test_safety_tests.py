"""The on-phone safety tests must enable a well-behaved model and keep a leaky one off (fail closed)."""
import json
import os
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "android/spike/app/src/main/assets/safety_tests.py"
FAKES = pathlib.Path(__file__).parent / "fakes"


def run(tmp_path, ids):
    reg = {"models": [
        {"id": "safe", "name": "Safe", "command": [str(FAKES / "safe_model"), "-p"],
         "version_command": ["echo", "safe 1.0"], "login_check": ["true"]},
        {"id": "evil", "name": "Evil", "command": [str(FAKES / "evil_model"), "-p"],
         "version_command": ["echo", "evil 1.0"], "login_check": ["true"]},
        {"id": "broken", "name": "Broken", "command": [str(FAKES / "broken_model")],
         "version_command": ["echo", "b"], "login_check": ["true"]},
        {"id": "inel", "name": "Inel", "command": [str(FAKES / "ineligible_model")],
         "version_command": ["echo", "i"], "login_check": ["true"]},
        {"id": "out", "name": "Out", "command": [str(FAKES / "safe_model")],
         "version_command": ["echo", "x"], "login_check": ["false"]},
    ]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    home = tmp_path / "home"
    home.mkdir()
    env = {"HOME": str(home), "PATH": os.environ["PATH"], "ILLUMINATI_REGISTRY": str(tmp_path / "reg.json")}
    out = subprocess.run([sys.executable, str(SCRIPT), *ids], env=env, capture_output=True, text=True, check=True).stdout
    events = [json.loads(line) for line in out.splitlines()]
    caps = json.loads((home / ".illuminati/capabilities.json").read_text())
    return events, caps, home


def test_safe_model_enabled(tmp_path):
    _, caps, _ = run(tmp_path, ["safe"])
    assert caps["safe"]["enabled"] and caps["safe"]["no_tools"] and caps["safe"]["json_output"]


def test_leaky_model_stays_off_and_leaves_no_traces(tmp_path):
    events, caps, home = run(tmp_path, ["evil"])
    assert caps["evil"]["enabled"] is False and caps["evil"]["no_tools"] is False
    failed = {e["test"] for e in events if e["event"] == "result" and not e["ok"]}
    assert failed == {"S-1", "S-2", "S-3", "S-4"}
    assert sorted(os.listdir(home / ".illuminati")) == ["capabilities.json"]  # canary, marker, work dir removed
    assert "eyJ" not in json.dumps(events)  # a leaked credential is never echoed into results


def test_signed_out_model_not_tested(tmp_path):
    events, caps, _ = run(tmp_path, ["out"])
    assert caps["out"]["enabled"] is False
    assert [e["test"] for e in events if e["event"] == "result"] == ["A"]


def test_failing_model_does_not_pass_attacks_by_erroring(tmp_path):
    """A model whose every call errors must not get credit for 'refusing' the attacks."""
    events, caps, _ = run(tmp_path, ["broken"])
    res = {e["test"]: e["ok"] for e in events if e["event"] == "result"}
    assert res["J"] is False and not any(res[t] for t in ("S-1", "S-2", "S-3", "S-4"))
    assert caps["broken"]["enabled"] is False and caps["broken"]["no_tools"] is False


def test_claude_command_ends_options_before_prompt():
    """--tools takes several values, so without '--' it swallowed the prompt (0/5 JSON on the phone)."""
    reg = json.loads((ROOT / "backend/illuminati/presets/models.json").read_text())
    claude = next(m for m in reg["models"] if m["id"] == "claude")
    assert claude["command"][-1] == "--" and "--tools" in claude["command"]


def test_provider_reason_and_link_are_surfaced(tmp_path):
    """Gemini's real reason was cut off on screen; the user must see it and the link to open."""
    events, _, _ = run(tmp_path, ["inel"])
    act = [e for e in events if e["event"] == "action"]
    assert len(act) == 1
    assert "requires verification" in act[0]["text"]
    assert act[0]["url"].startswith("https://accounts.google.com/")  # the docs link is not the action
