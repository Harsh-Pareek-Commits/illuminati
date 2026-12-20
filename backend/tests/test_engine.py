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


def test_repo_mode_end_to_end(tmp_path):
    """Scout -> edit -> review (asks for a test) -> revise with a new file -> agreed; all on a branch."""
    r = tmp_path / "proj"
    r.mkdir()
    (r / "Strikes.kt").write_text("val step = 50\n")
    (r / "README.md").write_text("# NIFTY Desk\n")
    env = {**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t",
           "GIT_COMMITTER_EMAIL": "t@t"}
    for c in (["init", "-q", "-b", "main"], ["add", "-A"], ["commit", "-q", "-m", "init"]):
        subprocess.run(["git", "-C", str(r), *c], check=True, env=env)
    ev = run(tmp_path, {"task": "make the step 100", "architect": "a", "critics": ["b"], "repo": str(r),
                        "run_id": "abc", "allow_changes": True}, env_extra={"FAKE_b": "reject_once"})
    kinds = [e.get("kind") for e in ev if e["event"] == "message"]
    assert kinds == ["scout", "draft", "review", "revision", "review"]
    d = done(ev)
    assert d["state"] == "CONVERGED" and d["repo"]["branch"] == "illuminati/abc"
    assert {f["path"] for f in d["repo"]["files"]} == {"Strikes.kt", "StrikesTest.kt"}
    assert "+val step = 100" in d["repo"]["diff"] and d["final"] == "Step is 100 and tested."
    head = subprocess.run(["git", "-C", str(r), "rev-parse", "--abbrev-ref", "HEAD"], capture_output=True, text=True)
    assert head.stdout.strip() == "illuminati/abc"  # main untouched
    main = subprocess.run(["git", "-C", str(r), "show", "main:Strikes.kt"], capture_output=True, text=True)
    assert main.stdout == "val step = 50\n"


def test_usage_is_read_and_reported(tmp_path):
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import read_usage
    claude = json.dumps({"type": "result", "result": "x", "usage": {"input_tokens": 1200, "output_tokens": 300,
                                                                     "cache_read_input_tokens": 50}})
    assert read_usage(claude) == {"input": 1200, "output": 300, "cached": 50}
    codex = "\n".join([json.dumps({"type": "turn.completed", "usage": {"input_tokens": 900, "output_tokens": 80}}),
                       json.dumps({"rate_limits": {"primary": {"used_percent": 42.0, "window_minutes": 300,
                                                               "resets_at": 1766300000}}})])
    u = read_usage(codex)
    assert u["input"] == 900 and u["limits"][0]["used_percent"] == 42.0 and u["limits"][0]["window_minutes"] == 300
    assert read_usage("plain text") == {}          # nothing reported, nothing guessed
    ev = run(tmp_path, {"task": "x", "architect": "a"})
    assert sum(1 for e in ev if e["event"] == "usage") == sum(1 for e in ev if e["event"] == "thinking")


def test_direct_mention_only_that_model_replies(tmp_path):
    ev = run(tmp_path, {"task": "@b how are you", "architect": "a", "direct": ["b"]})
    msgs = [e for e in ev if e["event"] == "message"]
    assert [(m["agent"], m["kind"]) for m in msgs] == [("b", "direct")] and msgs[0]["text"] == "Hi, this is b."
    assert done(ev)["state"] == "ANSWERED"
    assert [e["agent"] for e in ev if e["event"] == "thinking"] == ["b"]  # nobody else was called


def test_two_mentions_reply_in_order_and_unsafe_one_is_refused(tmp_path):
    ev = run(tmp_path, {"task": "@c @a thoughts?", "direct": ["c", "a", "b"]}, enabled=("a", "c"))
    assert [m["agent"] for m in ev if m["event"] == "message"] == ["c", "a"]
    assert any(e["event"] == "note" and "B" in e["text"] for e in ev)


def test_direct_mention_in_a_repo_project_sees_the_code(tmp_path):
    r = tmp_path / "proj"
    r.mkdir()
    (r / "Strikes.kt").write_text("val step = 50\n")
    env = {**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t",
           "GIT_COMMITTER_EMAIL": "t@t"}
    for c in (["init", "-q", "-b", "main"], ["add", "-A"], ["commit", "-q", "-m", "init"],
              ["remote", "add", "origin", "https://x:ghp_secret123@github.com/h/nifty.git"]):
        subprocess.run(["git", "-C", str(r), *c], check=True, env=env)
    ev = run(tmp_path, {"task": "@b is this connected to git?", "direct": ["b"], "repo": str(r)})
    msgs = [e for e in ev if e["event"] == "message"]
    assert msgs[-1]["text"].startswith("Strikes.kt sets the step to 50")
    assert any(e["event"] == "note" and "Strikes.kt" in e["text"] for e in ev)
    sys.path.insert(0, str(BACKEND))
    from illuminati import repo as R
    summary = R.git_summary(str(r))
    assert "github.com/h/nifty.git" in summary and "ghp_secret123" not in summary


def test_big_prompt_reaches_a_stdin_model(tmp_path):
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import call_model
    script = tmp_path / "count"
    script.write_text("#!/bin/sh\nprintf '{\"result\": \"%s\"}' \"$(wc -c | tr -d ' ')\"\n")
    script.chmod(0o755)
    text, _ = call_model({"command": [str(script)], "prompt_via": "stdin"}, "x" * 300_000)
    assert text == "300000"   # as one argument this would fail with E2BIG


def test_argument_prompt_is_cut_in_the_middle():
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import fit_arg, ARG_MAX_BYTES
    p = "ROLE AND RULES\n" + "code " * 60_000 + "\nRequest: is this connected to git?"
    out = fit_arg(p)
    assert len(out.encode()) <= ARG_MAX_BYTES
    assert out.startswith("ROLE AND RULES") and out.endswith("is this connected to git?") and "cut here" in out
    assert fit_arg("short") == "short"


def test_repo_is_read_only_unless_changes_are_allowed(tmp_path):
    """Default: the council reads the code and answers in words; no branch, no edits, even if a model writes
    edit blocks."""
    r = tmp_path / "proj"
    r.mkdir()
    (r / "Strikes.kt").write_text("val step = 50\n")
    env = {**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t",
           "GIT_COMMITTER_EMAIL": "t@t"}
    for c in (["init", "-q", "-b", "main"], ["add", "-A"], ["commit", "-q", "-m", "init"]):
        subprocess.run(["git", "-C", str(r), *c], check=True, env=env)
    ev = run(tmp_path, {"task": "review the strikes logic", "architect": "a", "critics": ["b"], "repo": str(r)})
    kinds = [e.get("kind") for e in ev if e["event"] == "message"]
    assert kinds[0] == "scout" and "draft" in kinds
    d = done(ev)
    assert "repo" not in d and d["state"] == "CONVERGED"
    assert (r / "Strikes.kt").read_text() == "val step = 50\n"
    head = subprocess.run(["git", "-C", str(r), "branch", "--list"], capture_output=True, text=True).stdout
    assert head.strip() == "* main"
    draft_prompt_marker = "don't write edit blocks"
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import p_draft, p_review
    assert draft_prompt_marker in p_draft({"task": "t", "code": "x"})
    assert draft_prompt_marker in p_review({"task": "t", "code": "x"}, "d", 1, [], "A", "B", "")


def test_follow_up_carries_the_conversation(tmp_path):
    """'Tell me now' after a failed turn must reach the council with the earlier question."""
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import p_draft, p_review, p_scout
    req = {"task": "Tell me now", "history": [
        {"who": "User", "text": "Check NIFTY Desk: are the buy and exit calls reliable?"},
        {"who": "Council", "text": "(failed: Argument list too long)"}]}
    for prompt in (p_draft(req), p_scout(req, "docs", "tree"), p_review(req, "draft", 1, [], "A", "B", "")):
        assert "are the buy and exit calls reliable" in prompt and "Tell me now" in prompt


# ---------- token use (v0.11.1) ----------

def _code():
    return {"summary": "Current branch: main", "docs": "--- docs/STATE.md ---\nPhase 0", "files": "=== a.py ===\nx = 1"}


def test_code_goes_in_full_only_to_the_draft():
    """Docs go to the architect's draft only; first-round critics get the files; later rounds get no code."""
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import p_draft, p_review, p_revise
    req = {"task": "review a.py", "code": _code()}
    draft = p_draft(req)
    assert "Phase 0" in draft and "x = 1" in draft
    first = p_review(req, "answer", 1, [], "A", "B", "", "first")
    assert "x = 1" in first and "Phase 0" not in first
    later = p_review(req, "answer v2", 2, [], "A", "B", "", "later", seen="answer")
    final = p_review(req, "answer v3", 3, [], "A", "B", "", "final", seen="answer v2")
    for p in (later, final):
        assert "x = 1" not in p and "Phase 0" not in p and "checked this answer against the project's code" in p
    revise = p_revise(req, "answer", "B: fix it", [{"by": "B", "problem": "p", "fix": "f"}])
    assert "x = 1" in revise and "Phase 0" not in revise
    assert "don't write edit blocks" in draft and "don't write edit blocks" in first  # still read-only


def test_later_rounds_send_only_the_changed_lines():
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import p_review
    old = "\n".join(f"- point {i}: unchanged detail about the code" for i in range(100))
    new = old.replace("point 50: unchanged", "point 50: CHANGED")
    later = p_review({"task": "t"}, new, 2, [], "A", "B", "", "later", seen=old)
    assert "CHANGED" in later and "point 10:" not in later and "unified diff" in later
    # a first review, or a rewrite too big for a diff to help, gets the whole answer
    assert "point 10:" in p_review({"task": "t"}, new, 1, [], "A", "B", "", "first", seen=old)
    rewrite = "\n".join(f"- other {i}" for i in range(100))
    assert "other 10" in p_review({"task": "t"}, rewrite, 2, [], "A", "B", "", "later", seen=old)


def test_earlier_result_is_not_sent_twice():
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import p_draft
    final = "The council's long earlier answer. " * 100
    req = {"task": "and for Bank Nifty?", "context": final,
           "history": [{"who": "User", "text": "Is NIFTY bullish?"}, {"who": "Council", "text": final[:1500]}]}
    p = p_draft(req)
    assert p.count("The council's long earlier answer.") == 100  # only the context copy
    assert "Is NIFTY bullish?" in p and "given in full above" in p
    # prompts that don't carry the earlier result keep the history entry
    from illuminati.engine import p_scout, p_review
    for other in (p_scout(req, "docs", "tree"), p_review(req, "draft", 1, [], "A", "B", "")):
        assert "The council's long earlier answer." in other and "given in full above" not in other
    # an earlier result too long to send in full is not replaced either
    long_req = dict(req, context="The council's long earlier answer. " * 300)
    assert "given in full above" not in p_draft(long_req)


def test_effort_args_go_right_after_the_program():
    sys.path.insert(0, str(BACKEND))
    from illuminati.engine import argv_and_input
    entry = {"command": ["codex", "exec", "--json"], "prompt_via": "stdin",
             "effort_args": {"low": ["-c", 'model_reasoning_effort="low"']}}
    assert argv_and_input(entry, "p", "low")[0] == ["codex", "-c", 'model_reasoning_effort="low"', "exec", "--json"]
    assert argv_and_input(entry, "p")[0] == ["codex", "exec", "--json"]
    assert argv_and_input({"command": ["claude", "-p"], "prompt_via": "stdin"}, "p", "low")[0] == ["claude", "-p"]


def test_direct_file_read_does_not_resend_docs_and_file_list(tmp_path):
    """An @mention that asks for files gets them in a second call, without the docs and file list again."""
    r = tmp_path / "proj"
    r.mkdir()
    (r / "Strikes.kt").write_text("val step = 50\n")
    (r / "README.md").write_text("# NIFTY Desk readme\n")
    env = {**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t",
           "GIT_COMMITTER_EMAIL": "t@t"}
    for c in (["init", "-q", "-b", "main"], ["add", "-A"], ["commit", "-q", "-m", "init"]):
        subprocess.run(["git", "-C", str(r), *c], check=True, env=env)
    log = tmp_path / "prompts.log"
    run(tmp_path, {"task": "@b what is the step?", "direct": ["b"], "repo": str(r)}, env_extra={"FAKE_LOG": str(log)})
    first, second = log.read_text().split("<<<END>>>\n")[:2]
    assert "Files in the repo" in first and "NIFTY Desk readme" in first
    assert "Files in the repo" not in second and "NIFTY Desk readme" not in second
    assert "val step = 50" in second and "Current branch" in second
