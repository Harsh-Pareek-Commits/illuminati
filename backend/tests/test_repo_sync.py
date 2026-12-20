"""Auto-sync: the phone's copy follows GitHub without ever losing or moving local work."""
import json
import os
import subprocess

import pytest

from illuminati import repo as R

ENV = {**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t",
       "GIT_COMMITTER_EMAIL": "t@t"}


def g(repo, *args):
    return subprocess.run(["git", "-C", str(repo), *args], check=True, env=ENV, capture_output=True,
                          text=True).stdout.strip()


def commit(repo, path, text, msg):
    (repo / path).write_text(text)
    g(repo, "add", "-A")
    g(repo, "commit", "-q", "-m", msg)


@pytest.fixture
def pair(tmp_path):
    """origin (bare), upstream (where 'GitHub' gets new commits) and phone (the app's clone)."""
    origin, up, phone = tmp_path / "origin.git", tmp_path / "up", tmp_path / "phone"
    subprocess.run(["git", "init", "-q", "--bare", "-b", "main", str(origin)], check=True)
    subprocess.run(["git", "clone", "-q", str(origin), str(up)], check=True, env=ENV, capture_output=True)
    g(up, "checkout", "-q", "-b", "main")
    commit(up, "a.txt", "one\n", "first")
    g(up, "push", "-q", "origin", "main")
    subprocess.run(["git", "clone", "-q", str(origin), str(phone)], check=True, env=ENV, capture_output=True)
    return up, phone


def push_new(up, n=1):
    for i in range(n):
        commit(up, f"n{i}.txt", f"{i}\n", f"new {i}")
    g(up, "push", "-q", "origin", "main")


def test_up_to_date_changes_nothing(pair):
    _, phone = pair
    out = R.sync(str(phone))
    assert out["ok"] and not out["changed"] and out["new"] == 0 and out["on"] == "main"


def test_fast_forwards_clean_default_branch(pair):
    up, phone = pair
    push_new(up, 2)
    out = R.sync(str(phone))
    assert out["changed"] and out["new"] == 2
    assert g(phone, "rev-parse", "HEAD") == g(up, "rev-parse", "HEAD")
    assert (phone / "n1.txt").exists()


def test_uncommitted_edits_on_default_branch_are_left_alone(pair):
    up, phone = pair
    push_new(up)
    (phone / "a.txt").write_text("my local edit\n")
    before = g(phone, "rev-parse", "HEAD")
    out = R.sync(str(phone))
    assert not out["changed"] and out["note"]
    assert g(phone, "rev-parse", "HEAD") == before
    assert (phone / "a.txt").read_text() == "my local edit\n"


def test_unpushed_council_change_stays_checked_out(pair):
    up, phone = pair
    R.start_branch(str(phone), "illuminati/abc")
    (phone / "a.txt").write_text("council change\n")
    g(phone, "add", "-A")  # the change sits staged, as after a change run
    push_new(up)
    out = R.sync(str(phone))
    assert out["on"] == "illuminati/abc" and out["changed"] and out["note"]
    assert g(phone, "rev-parse", "--abbrev-ref", "HEAD") == "illuminati/abc"
    assert (phone / "a.txt").read_text() == "council change\n"
    assert g(phone, "rev-parse", "main") == g(up, "rev-parse", "HEAD")  # main moved underneath


def test_clean_council_branch_switches_back_to_latest(pair):
    up, phone = pair
    R.start_branch(str(phone), "illuminati/done")  # e.g. the change was pushed: tree clean
    push_new(up)
    out = R.sync(str(phone))
    assert out["on"] == "main"
    assert g(phone, "rev-parse", "HEAD") == g(up, "rev-parse", "HEAD")


def test_stay_never_switches_branch(pair):
    up, phone = pair
    R.start_branch(str(phone), "illuminati/running")  # a change run in progress elsewhere
    push_new(up)
    out = R.sync(str(phone), switch=False)
    assert out["on"] == "illuminati/running"
    assert g(phone, "rev-parse", "--abbrev-ref", "HEAD") == "illuminati/running"
    assert g(phone, "rev-parse", "main") == g(up, "rev-parse", "HEAD")


def test_diverged_default_branch_is_not_merged(pair):
    up, phone = pair
    commit(phone, "local.txt", "x\n", "local only")
    local = g(phone, "rev-parse", "HEAD")
    push_new(up)
    out = R.sync(str(phone))
    assert not out["changed"] and "left as it is" in out["note"]
    assert g(phone, "rev-parse", "HEAD") == local


def test_cli_pull_and_sync_print_one_json_line(pair, capsys):
    up, phone = pair
    push_new(up)
    R.main(["sync", str(phone)])
    out = json.loads(capsys.readouterr().out.strip())
    assert out["ok"] and out["changed"] and out["head"]
    R.main(["pull", str(phone), "--stay"])
    out = json.loads(capsys.readouterr().out.strip())
    assert out["ok"] and not out["changed"]


def test_cli_reports_errors_as_json(tmp_path, capsys):
    R.main(["sync", str(tmp_path / "missing")])
    out = json.loads(capsys.readouterr().out.strip())
    assert out["ok"] is False and out["error"]


def test_hung_fetch_is_reported_not_waited_on(pair, monkeypatch, capsys):
    """A dead network must not hang a chat: the fetch has a timeout and the app gets ok false."""
    _, phone = pair
    seen = {}
    real = R.git

    def slow(repo, *args, check=True, timeout=None):
        if args and args[0] == "fetch":
            seen["timeout"] = timeout
            raise subprocess.TimeoutExpired(["git", "fetch"], timeout)
        return real(repo, *args, check=check, timeout=timeout)

    monkeypatch.setattr(R, "git", slow)
    R.main(["sync", str(phone)])
    out = json.loads(capsys.readouterr().out.strip())
    assert out == {"ok": False, "error": "timed out"}
    assert seen["timeout"] == R.FETCH_TIMEOUT
