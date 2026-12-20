"""Debate engine: draft -> reviews -> revise until converged, with fail-closed model selection."""
import json
import os
import pathlib
import subprocess
import sys

BACKEND = pathlib.Path(__file__).resolve().parents[1]
FAKE = pathlib.Path(__file__).parent / "fakes" / "council_model"


def run(tmp_path, req, enabled=("a", "b", "c"), env_extra=None):
    reg = {"models": [{"id": i, "name": i.upper(), "command": [str(FAKE), i, "-p"],
                       "auth_error_patterns": ["login required"], "quota_error_patterns": ["quota"]}
                      for i in ("a", "b", "c")]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    home = tmp_path / "home"
    (home / ".illuminati").mkdir(parents=True)
    (home / ".illuminati/capabilities.json").write_text(json.dumps({i: {"enabled": True} for i in enabled}))
    env = {"HOME": str(home), "PATH": os.environ["PATH"], "ILLUMINATI_REGISTRY": str(tmp_path / "reg.json"),
           "PYTHONPATH": str(BACKEND), **(env_extra or {})}
    out = subprocess.run([sys.executable, "-m", "illuminati.engine"], input=json.dumps(req), env=env,
                         capture_output=True, text=True, check=True, timeout=60).stdout
    return [json.loads(line) for line in out.splitlines()]


def done(events):
    return events[-1]


def test_converges_first_round(tmp_path):
    ev = run(tmp_path, {"task": "plan a trip", "architect": "a"})
    assert done(ev)["state"] == "CONVERGED" and done(ev)["final"] == "Plan v1"
    reviews = [e for e in ev if e.get("kind") == "review"]
    assert {r["agent"] for r in reviews} == {"b", "c"} and reviews[0]["issues"][0]["severity"] == "P3"


def test_revises_then_converges(tmp_path):
    ev = run(tmp_path, {"task": "plan", "architect": "a"}, env_extra={"FAKE_b": "reject_once"})
    kinds = [e["kind"] for e in ev if e["event"] == "message"]
    assert kinds == ["draft", "review", "review", "revision", "review", "review"]
    assert done(ev)["state"] == "CONVERGED" and done(ev)["final"] == "Plan v2 with a budget"


def test_round_limit_in_quick_mode(tmp_path):
    ev = run(tmp_path, {"task": "x", "architect": "a", "mode": "quick", "critics": ["b"]},
             env_extra={"FAKE_b": "reject_once"})
    assert done(ev)["state"] == "CONVERGED"  # quick: 2 rounds is enough for one revision


def test_garbage_critic_is_dropped(tmp_path):
    ev = run(tmp_path, {"task": "x", "architect": "a"}, env_extra={"FAKE_b": "garbage"})
    assert done(ev)["state"] == "PARTIAL_REVIEW"
    assert any(e["event"] == "note" and "B" in e["text"] for e in ev)


def test_auth_failure_pauses(tmp_path):
    ev = run(tmp_path, {"task": "x", "architect": "a"}, env_extra={"FAKE_b": "fail"})
    assert done(ev)["state"] == "PAUSED_AUTH"


def test_only_enabled_models_run(tmp_path):
    ev = run(tmp_path, {"task": "x", "architect": "c"}, enabled=("a", "b"))
    roles = ev[0]
    assert roles["architect"] == "a" and roles["critics"] == ["b"]  # c failed its safety tests: never used


def test_no_enabled_models_fails_closed(tmp_path):
    ev = run(tmp_path, {"task": "x"}, enabled=())
    assert done(ev)["state"] == "FAILED" and len(ev) == 1


def test_parse_review_rejects_two_objects():
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import parse_review
    import pytest
    with pytest.raises(ValueError):
        parse_review('{"verdict":"approved","issues":[]} {"verdict":"approved","issues":[]}')
    # the issues decide: a P1 can't be "approved"
    assert parse_review('{"verdict":"approved","issues":[{"severity":"P1","problem":"x"}]}')["verdict"] \
        == "changes_required"


def test_error_inside_json_envelope_is_a_failure(tmp_path):
    """Antigravity exits 0 with status ERROR; that must not be read as an (empty) answer."""
    ev = run(tmp_path, {"task": "x", "architect": "a"}, env_extra={"FAKE_b": "envelope_error"})
    assert done(ev)["state"] == "PAUSED_QUOTA"


def test_codex_jsonl_agent_message_is_extracted():
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import extract_text
    out = "\n".join([json.dumps({"type": "thread.started"}),
                     json.dumps({"type": "item.completed", "item": {"type": "reasoning", "text": "thinking"}}),
                     json.dumps({"type": "item.completed", "item": {"type": "agent_message", "text": "Answer"}}),
                     json.dumps({"type": "turn.completed", "usage": {"input_tokens": 5}})])
    assert extract_text(out) == "Answer"


def test_conversation_is_human(tmp_path):
    """Critics speak in their own words; the architect answers them before the revised answer."""
    ev = run(tmp_path, {"task": "plan", "architect": "a"}, env_extra={"FAKE_b": "reject_once"})
    review = next(e for e in ev if e.get("kind") == "review" and e["agent"] == "b")
    assert review["text"].startswith("A, I like the route")
    rev = next(e for e in ev if e.get("kind") == "revision")
    assert rev["reply"] == "Fair point, B. I added a budget." and rev["text"] == "Plan v2 with a budget"


def test_split_reply_without_marker_keeps_everything_as_answer():
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import split_reply
    assert split_reply("just the answer") == ("", "just the answer")
    assert split_reply("hi\n===\n") == ("", "hi\n===")  # empty answer after the marker: don't lose text


def test_last_points_are_worked_in_when_critics_never_agree(tmp_path):
    ev = run(tmp_path, {"task": "x", "architect": "a", "mode": "quick", "critics": ["b"]},
             env_extra={"FAKE_b": "always_reject"})
    revs = [e for e in ev if e.get("kind") == "revision"]
    assert revs[-1].get("final") is True
    d = done(ev)
    assert d["state"] == "ROUND_LIMIT_REACHED" and d["resolved"] is True and d["final"] == revs[-1]["text"]


def test_final_round_prompt_asks_for_agreement():
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import p_review
    req = {"task": "t"}
    assert "LAST round" in p_review(req, "d", 3, [], "Claude", "Codex", "", "final")
    assert "Do not raise new" in p_review(req, "d", 2, [], "Claude", "Codex", "", "later")
    assert "LAST round" not in p_review(req, "d", 1, [], "Claude", "Codex", "", "first")
