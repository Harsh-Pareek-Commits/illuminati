"""Pictures made by a model's own image tool: collected after the call, only real picture files kept."""
import base64
import json
import os
import sys
import time

from illuminati import engine as E
from illuminati import pictures as P

PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 3000


def test_only_real_pictures_are_kept(tmp_path, monkeypatch):
    monkeypatch.setattr(P, "OUT_ROOT", str(tmp_path / "out"))
    good = tmp_path / "w" / "a.png"
    good.parent.mkdir()
    good.write_bytes(PNG)
    fake = tmp_path / "w" / "b.png"
    fake.write_bytes(b"not a picture" * 200)
    since = time.time() - 5
    found = P.new_files([str(tmp_path / "w")], since)
    saved = P.keep(found, [], "r1", "codex")
    assert len(saved) == 1 and open(saved[0], "rb").read() == PNG and saved[0].endswith(".png")


def test_old_files_are_ignored(tmp_path):
    old = tmp_path / "old.png"
    old.write_bytes(PNG)
    os.utime(old, (time.time() - 3600, time.time() - 3600))
    assert P.new_files([str(tmp_path)], time.time() - 5) == []


def test_pictures_inside_json_output(tmp_path):
    b64 = base64.b64encode(PNG).decode()
    out = json.dumps({"type": "item", "item": {"image": b64}}) + "\n" + json.dumps({"x": "data:image/png;base64," + b64})
    assert P.from_output(out) == [PNG, PNG]
    assert P.from_output(json.dumps({"x": "iVBORw0KGgo" + "A" * 100})) == []  # too short to be a picture


FAKE = r'''#!/usr/bin/env python3
import json, sys
p = sys.stdin.read()
if p.startswith("Generate this image"):
    open("made.png", "wb").write(b"\x89PNG\r\n\x1a\n" + b"\x00" * 3000)
    print(json.dumps({"result": "done"}))
elif "a critic in a small council" in p:
    print(json.dumps({"result": json.dumps({"verdict": "approved", "issues": [], "message": "ok"})}))
elif "will make it with their own image tools" in p and "a cat" in p:
    print(json.dumps({"result": "```image\n" + json.dumps({"prompt": "a cat on a sofa"}) + "\n```"}))
else:
    print(json.dumps({"result": "Plain answer"}))
'''


def run_inproc(tmp_path, monkeypatch, req, makes):
    fake = tmp_path / "fake.py"
    fake.write_text(FAKE)
    reg = {"models": [{"id": i, "name": i.upper(), "command": [sys.executable, str(fake), i], "prompt_via": "stdin"}
                      for i in ("a", "b", "c")]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    (tmp_path / "caps.json").write_text(json.dumps({i: {"enabled": True, "makes_images": i in makes} for i in "abc"}))
    monkeypatch.setattr(E, "REGISTRY", str(tmp_path / "reg.json"))
    monkeypatch.setattr(E, "CAPS", str(tmp_path / "caps.json"))
    monkeypatch.setattr(P, "OUT_ROOT", str(tmp_path / "out"))
    monkeypatch.setattr(P, "HOME", str(tmp_path / "nohome"))
    events = []
    monkeypatch.setattr(E, "emit", lambda **o: events.append(o))
    E.run(req)
    return events


def test_every_model_with_pictures_makes_one_and_the_others_dont(tmp_path, monkeypatch):
    ev = run_inproc(tmp_path, monkeypatch, {"task": "make a picture of a cat", "architect": "a"}, makes={"b", "c"})
    pics = [e for e in ev if e.get("kind") == "picture"]
    assert [p["agent"] for p in pics] == ["b", "c"]
    for p in pics:
        assert len(p["images"]) == 1 and open(p["images"][0], "rb").read().startswith(b"\x89PNG")
    assert ev[-1]["state"] == "ANSWERED" and "B, C" in ev[-1]["final"]


def test_no_picture_talk_when_no_model_can_make_them(tmp_path, monkeypatch):
    ev = run_inproc(tmp_path, monkeypatch, {"task": "make a picture of a cat", "architect": "a"}, makes=set())
    assert not [e for e in ev if e.get("kind") == "picture"] and ev[-1]["final"] == "Plain answer"


def test_mention_of_a_picture_maker(tmp_path, monkeypatch):
    ev = run_inproc(tmp_path, monkeypatch, {"task": "@b draw a cat", "direct": ["b"]}, makes={"b"})
    pics = [e for e in ev if e.get("kind") == "picture"]
    assert [p["agent"] for p in pics] == ["b"] and ev[-1]["state"] == "ANSWERED"
