"""Pictures made by a model's own image tool: collected after the call, only real picture files kept."""
import base64
import json
import subprocess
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
elif p.startswith("The user wants pictures made") and "colour schemes" in p:
    blocks = "".join("```image\n" + json.dumps({"prompt": "house in scheme " + str(i)}) + "\n```\n" for i in (1, 2, 3))
    print(json.dumps({"result": blocks}))
elif p.startswith("The user wants pictures made"):
    print(json.dumps({"result": "I can't make pictures."}))
elif "will make it with their own image tools" in p and "a cat" in p:
    print(json.dumps({"result": "```image\n" + json.dumps({"prompt": "a cat on a sofa"}) + "\n```"}))
else:
    print(json.dumps({"result": "Plain answer"}))
'''


def run_inproc(tmp_path, monkeypatch, req, makes, tested=True):
    fake = tmp_path / "fake.py"
    fake.write_text(FAKE)
    reg = {"models": [{"id": i, "name": i.upper(), "command": [sys.executable, str(fake), i], "prompt_via": "stdin"}
                      for i in ("a", "b", "c")]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    (tmp_path / "caps.json").write_text(json.dumps({i: dict({"enabled": True}, **({"makes_images": i in makes} if tested else {})) for i in "abc"}))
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


def test_asking_for_pictures_goes_to_the_makers_even_when_the_architect_cant_draw(tmp_path, monkeypatch):
    ev = run_inproc(tmp_path, monkeypatch, {"task": "Genarate the images", "architect": "a",
                                            "history": [{"who": "User", "text": "paint my house"}]}, makes={"b", "c"})
    pics = [e for e in ev if e.get("kind") == "picture"]
    assert [p["agent"] for p in pics] == ["b", "c"]  # the architect's "I can't" never reaches the chat
    assert not [e for e in ev if e.get("kind") in ("draft", "review")]
    assert "paint my house" in pics[0]["text"] and ev[-1]["state"] == "ANSWERED"


def test_several_pictures_are_shared_out_between_the_makers(tmp_path, monkeypatch):
    ev = run_inproc(tmp_path, monkeypatch, {"task": "make images of the colour schemes", "architect": "a"},
                    makes={"b", "c"})
    pics = [e for e in ev if e.get("kind") == "picture"]
    assert [(p["agent"], p["text"][-1]) for p in pics] == [("b", "1"), ("c", "2"), ("b", "3")]


def test_user_is_told_to_run_the_picture_test(tmp_path, monkeypatch):
    ev = run_inproc(tmp_path, monkeypatch, {"task": "generate the images", "architect": "a"}, makes=set(),
                    tested=False)
    notes = [e["text"] for e in ev if e.get("event") == "note"]
    assert any("run the safety tests" in n for n in notes) and ev[-1]["final"] == "Plain answer"
    ev = run_inproc(tmp_path, monkeypatch, {"task": "generate the images", "architect": "a"}, makes=set())
    assert any("No model could make a picture in its picture test" in e.get("text", "") for e in ev)


def test_questions_and_code_tasks_are_not_picture_requests():
    assert E.wants_picture({"task": "Genarate the images"})
    assert E.wants_picture({"task": "can you make 4 pictures of the house in these colours"})
    assert not E.wants_picture({"task": "why can't you generate images?"})
    assert not E.wants_picture({"task": "make the image loader faster", "repo": "/r"})
    assert not E.wants_picture({"task": "summarise this article"})


def test_mentioned_maker_makes_the_picture_straight_away(tmp_path, monkeypatch):
    ev = run_inproc(tmp_path, monkeypatch, {"task": "@b generate the image", "direct": ["b"]}, makes={"b"})
    assert [e["agent"] for e in ev if e.get("kind") == "picture"] == ["b"]
    assert not [e for e in ev if e.get("kind") == "direct"]


def test_users_photo_goes_to_the_maker_and_a_copy_of_it_isnt_a_result(tmp_path, monkeypatch):
    photo = tmp_path / "home" / "photo.png"
    photo.parent.mkdir()
    photo.write_bytes(b"\x89PNG\r\n\x1a\n" + b"\x01" * 3000)
    seen = {}

    def fake_run(argv, cwd, **kw):
        seen["argv"] = argv
        (tmp_path / "home" / "copy.png").write_bytes(photo.read_bytes())  # a CLI keeping a copy of its input
        return subprocess.CompletedProcess(argv, 0, "{}", "")
    monkeypatch.setattr(E.subprocess, "run", fake_run)
    monkeypatch.setattr(P, "HOME", str(tmp_path / "home"))
    monkeypatch.setattr(P, "OUT_ROOT", str(tmp_path / "out"))
    entry = {"command": ["m", "exec", "{prompt}"], "image_args": ["--image", "{file}"]}
    paths, _ = E.generate_picture(entry, "make it blue", "r1", "m", [str(photo)])
    assert seen["argv"][2:4] == ["--image", str(photo)] and "Start from the attached picture" in seen["argv"][-1]
    assert paths == []
    plain, _ = E.generate_picture({"command": ["m", "{prompt}"]}, "x", "r2", "m", [str(photo)])
    assert "--image" not in seen["argv"] and "Start from" not in seen["argv"][-1]
