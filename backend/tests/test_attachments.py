"""Attachments: only files the app saved are read; text goes to every model, pictures only to models that take them."""
import base64
import hashlib
import json
import os

import pytest

from illuminati import engine as E
from illuminati import freeapi as F

from test_engine import done


@pytest.fixture
def adir(tmp_path, monkeypatch):
    d = tmp_path / "home" / ".illuminati" / "attachments" / "chat1"
    d.mkdir(parents=True)
    monkeypatch.setattr(E, "ATTACH_DIR", str(tmp_path / "home" / ".illuminati" / "attachments"))
    return d


def test_only_saved_attachments_are_read(adir, tmp_path):
    (adir / "a.txt").write_text("hello notes")
    secret = tmp_path / "secret.txt"
    secret.write_text("token")
    assert E.safe_attachment(str(adir / "a.txt"))
    assert E.safe_attachment(str(secret)) is None
    assert E.safe_attachment(str(adir / ".." / ".." / ".." / "secret.txt")) is None
    os.symlink(secret, adir / "link.txt")
    assert E.safe_attachment(str(adir / "link.txt")) is None  # a link out of the folder doesn't count


def test_text_goes_into_the_request_and_pictures_are_collected(adir):
    (adir / "notes.txt").write_text("budget is 40k")
    (adir / "p.jpg").write_bytes(b"\xff\xd8jpeg")
    req = {"task": "plan", "attachments": [
        {"name": "notes.txt", "kind": "text", "path": str(adir / "notes.txt")},
        {"name": "photo", "kind": "image", "path": str(adir / "p.jpg")},
        {"name": "evil", "kind": "image", "path": "/etc/passwd"}]}
    out, pics, names = E.with_attachments(req)
    assert "--- notes.txt ---\nbudget is 40k" in out["task"] and out["task"].startswith("plan")
    assert pics == [str(adir / "p.jpg")] and names == ["photo"]


def test_text_attachments_are_capped(adir, monkeypatch):
    monkeypatch.setattr(E, "ATTACH_TEXT_MAX", 50)
    (adir / "big.txt").write_text("x" * 500)
    out, _, _ = E.with_attachments({"task": "t", "attachments": [{"name": "big", "kind": "text", "path": str(adir / "big.txt")}]})
    assert "(cut short here)" in out["task"] and out["task"].count("x") == 50


def test_picture_args_go_before_the_prompt():
    e = {"command": ["m", "-p", "{prompt}"], "image_args": ["--image", "{file}"]}
    argv, _ = E.argv_and_input(e, "hi", None, ["/a.jpg", "/b.jpg"])
    assert argv == ["m", "-p", "--image", "/a.jpg", "--image", "/b.jpg", "hi"]
    e2 = {"command": ["codex", "exec", "--json"], "prompt_via": "stdin", "image_args": ["--image", "{file}"]}
    assert E.argv_and_input(e2, "hi", None, ["/a.jpg"])[0] == ["codex", "exec", "--json", "--image", "/a.jpg"]
    assert E.argv_and_input({"command": ["m"]}, "hi", None, ["/a.jpg"])[0] == ["m", "hi"]  # can't see pictures


def test_fingerprint_unchanged_for_models_without_picture_support():
    e = {"command": ["m"], "install": "x"}
    keep = {k: e.get(k) for k in E.RUN_FIELDS}
    assert E.fingerprint(e) == hashlib.sha256(json.dumps(keep, sort_keys=True).encode()).hexdigest()[:16]
    assert E.fingerprint(dict(e, image_args=["--image", "{file}"])) != E.fingerprint(e)  # adding it needs new tests


def run_engine(tmp_path, req, extra):
    import subprocess
    import sys
    from test_engine import BACKEND, FAKE
    reg = {"models": [{"id": i, "name": i.upper(), "command": [str(FAKE), i, "-p"], **extra.get(i, {})} for i in "abc"]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    home = tmp_path / "home"
    (home / ".illuminati").mkdir(parents=True, exist_ok=True)
    caps = {i: {"enabled": True, "fingerprint": E.fingerprint(m)} for i, m in ((m["id"], m) for m in reg["models"])}
    (home / ".illuminati/capabilities.json").write_text(json.dumps(caps))
    env = {"HOME": str(home), "PATH": os.environ["PATH"], "ILLUMINATI_REGISTRY": str(tmp_path / "reg.json"),
           "PYTHONPATH": str(BACKEND), "FAKE_LOG": str(tmp_path / "p.log")}
    out = subprocess.run([sys.executable, "-m", "illuminati.engine"], input=json.dumps(req), env=env,
                         capture_output=True, text=True, check=True, timeout=60).stdout
    return [json.loads(line) for line in out.splitlines()]


def test_engine_tells_each_model_about_pictures(tmp_path):
    att = tmp_path / "home" / ".illuminati" / "attachments" / "c"
    att.mkdir(parents=True)
    (att / "p.jpg").write_bytes(b"\xff\xd8")
    ev = run_engine(tmp_path, {"task": "what is this", "architect": "a",
                               "attachments": [{"name": "photo.jpg", "kind": "image", "path": str(att / "p.jpg")}]},
                    {"a": {"image_args": ["--image", "{file}"]}})
    assert done(ev)["state"] == "CONVERGED"
    note = next(e["text"] for e in ev if e.get("event") == "note" and "can't see pictures" in e.get("text", ""))
    assert note.startswith("B, C can't see pictures") and "A" not in note.split(" can't")[0].replace("B, C", "")
    prompts = (tmp_path / "p.log").read_text().split("<<<END>>>")
    a_prompt = next(p for p in prompts if "You are the architect" in p)
    b_prompt = next(p for p in prompts if "a critic in a small council" in p)
    assert "They are included with this message" in a_prompt
    assert "that you can't see here" in b_prompt


def test_free_key_client_sends_pictures_as_data(tmp_path):
    p = tmp_path / "x.png"
    p.write_bytes(b"\x89PNG")
    part = F.image_part(str(p))
    assert part["image_url"]["url"] == "data:image/png;base64," + base64.b64encode(b"\x89PNG").decode()
    with pytest.raises(F.ApiError):
        F.image_part(str(tmp_path / "x.exe"))


def test_a_picture_from_earlier_in_the_chat_is_marked_and_text_from_earlier_is_not_sent(adir):
    (adir / "p.jpg").write_bytes(b"\xff\xd8jpeg")
    (adir / "n.txt").write_text("old notes")
    req, pics, names = E.with_attachments({"task": "make the picture blue", "attachments": [
        {"name": "house.jpg", "kind": "image", "path": str(adir / "p.jpg"), "earlier": True},
        {"name": "notes.txt", "kind": "text", "path": str(adir / "n.txt"), "earlier": True}]})
    assert pics == [str(adir / "p.jpg")] and names == ["house.jpg (sent earlier in this chat)"]
    assert req["task"] == "make the picture blue"

    req, pics, _ = E.with_attachments({"task": "what's the capital of France?", "attachments": [
        {"name": "house.jpg", "kind": "image", "path": str(adir / "p.jpg"), "earlier": True}]})
    assert pics == []  # an unrelated message doesn't carry the old photo (tokens)
