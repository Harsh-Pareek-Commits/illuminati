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


def test_no_drawing_passed_off_as_a_picture_when_no_model_can_make_one(tmp_path, monkeypatch):
    ev = run_inproc(tmp_path, monkeypatch, {"task": "make a picture of a cat", "architect": "a"}, makes=set())
    assert not [e for e in ev if e.get("kind") in ("picture", "draft")]  # no model call, no SVG sketch
    assert ev[-1]["state"] == "FAILED" and ev[-1]["final"] is None
    assert "no real picture can be made here" in ev[-1]["summary"]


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
    assert "run the safety tests" in ev[-1]["summary"] and ev[-1]["final"] is None
    ev = run_inproc(tmp_path, monkeypatch, {"task": "generate the images", "architect": "a"}, makes=set())
    assert "No model could make a picture in its picture test" in ev[-1]["summary"]


def test_questions_and_code_tasks_are_not_picture_requests():
    assert E.wants_picture({"task": "Genarate the images"})
    assert E.wants_picture({"task": "can you make 4 pictures of the house in these colours"})
    assert not E.wants_picture({"task": "why can't you generate images?"})
    assert not E.wants_picture({"task": "make the image loader faster", "repo": "/r"})
    assert not E.wants_picture({"task": "make the image loader faster"})
    assert not E.wants_picture({"task": "make the image upload work", "repo": "/r"})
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


# ---------- v0.22.0: real pictures, screens built as pages, no SVG sketches ----------

SCREEN_FAKE = r'''#!/usr/bin/env python3
import json, os, sys
p = sys.stdin.read()
log = os.environ.get("FAKE_LOG")
if log:
    open(log, "a").write(p + "<<<END>>>")
me = sys.argv[1]
if p.startswith("Generate this image"):
    if me in os.environ.get("MAKERS", ""):
        open("made.png", "wb").write(b"\x89PNG\r\n\x1a\n" + b"\x00" * 3000)
    print(json.dumps({"result": "done"}))
elif "First decide which files you need to read" in p:
    print(json.dumps({"result": json.dumps({"message": "I'll read the screen.", "files": ["assets/index.html"]})}))
elif p.startswith("The user wants to see pictures of screens"):
    if me in os.environ.get("NO_SCREEN", ""):
        print(json.dumps({"result": "I can only describe it."}))
    else:
        print(json.dumps({"result": "Here are the screens.\n```screen\n<html><body><h1>Orders</h1></body></html>\n```\n"}))
elif p.startswith("The user wants pictures made"):
    print(json.dumps({"result": "```image\n" + json.dumps({"prompt": "a cat on a sofa"}) + "\n```"}))
elif "a critic in a small council" in p:
    print(json.dumps({"result": json.dumps({"verdict": "approved", "issues": [], "message": "ok"})}))
else:
    print(json.dumps({"result": "Plain answer"}))
'''


def run_screens(tmp_path, monkeypatch, req, caps=None, extra=None, env=None):
    fake = tmp_path / "sfake.py"
    fake.write_text(SCREEN_FAKE)
    reg = {"models": [dict({"id": i, "name": i.upper(), "command": [sys.executable, str(fake), i], "prompt_via": "stdin"},
                           **((extra or {}).get(i, {}))) for i in ("a", "b", "c")]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    caps = caps or {i: {"enabled": True, "makes_images": False} for i in "abc"}
    (tmp_path / "caps.json").write_text(json.dumps(caps))
    monkeypatch.setattr(E, "REGISTRY", str(tmp_path / "reg.json"))
    monkeypatch.setattr(E, "CAPS", str(tmp_path / "caps.json"))
    monkeypatch.setattr(P, "OUT_ROOT", str(tmp_path / "out"))
    monkeypatch.setattr(P, "HOME", str(tmp_path / "nohome"))
    for k, v in (env or {}).items():
        monkeypatch.setenv(k, v)
    events = []
    monkeypatch.setattr(E, "emit", lambda **o: events.append(o))
    E.run(req)
    return events


def test_picture_kinds():
    assert E.picture_kind({"task": "create images of the UI"}) == "screen"
    assert E.picture_kind({"task": "show me a mockup of the settings screen"}) == "screen"
    assert E.picture_kind({"task": "make a picture of a cat"}) == "photo"
    assert E.picture_kind({"task": "Genarate the images", "history": [{"who": "User", "text": "paint my house"}]}) == "photo"
    ui_talk = [{"who": "Claude", "text": "The new screen layout: orders screen, settings screen, reports dashboard."}]
    assert E.picture_kind({"task": "generate the images", "history": ui_talk}) == "screen"
    # in a code project a short ask is about its screens; longer asks are code work unless they name a screen
    assert E.picture_kind({"task": "generate the images", "repo": "/r"}) == "screen"
    assert E.picture_kind({"task": "create proper images of the redesigned UI", "repo": "/r"}) == "screen"
    assert E.picture_kind({"task": "make the image picker accept webp files from the gallery app", "repo": "/r"}) is None
    assert E.picture_kind({"task": "why can't you create images?"}) is None
    assert E.picture_kind({"task": "create images of the UI", "repo": "/r", "allow_changes": True}) is None


def test_ui_pictures_are_built_as_screens_not_sketched(tmp_path, monkeypatch):
    ev = run_screens(tmp_path, monkeypatch, {"task": "create images of the UI", "architect": "a"})
    d = ev[-1]
    assert d["state"] == "ANSWERED" and E.parse_screens(d["final"]) == ["<html><body><h1>Orders</h1></body></html>"]
    assert not [e for e in ev if e.get("kind") == "review"]  # no debate over a picture
    assert "```svg" not in d["final"]


def test_next_model_builds_the_screens_when_the_first_cant(tmp_path, monkeypatch):
    ev = run_screens(tmp_path, monkeypatch, {"task": "create images of the UI", "architect": "a"},
                     env={"NO_SCREEN": "a"})
    d = ev[-1]
    assert d["state"] == "ANSWERED" and d["summary"].startswith("Built by B")


def test_when_no_one_builds_a_screen_the_user_is_told(tmp_path, monkeypatch):
    ev = run_screens(tmp_path, monkeypatch, {"task": "create images of the UI", "architect": "a"},
                     env={"NO_SCREEN": "abc"})
    assert ev[-1]["state"] == "FAILED" and "No screen came back" in ev[-1]["summary"]


def test_untested_model_with_an_image_tool_tries_to_make_the_photo(tmp_path, monkeypatch):
    caps = {"a": {"enabled": True}, "b": {"enabled": True}, "c": {"enabled": True, "makes_images": False}}
    extra = {"b": {"image_tool": True}, "c": {"image_tool": True}}
    ev = run_screens(tmp_path, monkeypatch, {"task": "make a picture of a cat", "architect": "a"}, caps, extra,
                     env={"MAKERS": "b"})
    assert [e["agent"] for e in ev if e.get("kind") == "picture"] == ["b"]  # c failed its picture test: not asked
    assert any("hasn't run the picture test yet" in e.get("text", "") for e in ev)
    assert ev[-1]["state"] == "ANSWERED"


def test_untested_maker_that_returns_nothing_gives_a_clear_message(tmp_path, monkeypatch):
    caps = {i: {"enabled": True} for i in "abc"}
    ev = run_screens(tmp_path, monkeypatch, {"task": "make a picture of a cat", "architect": "a"}, caps,
                     {"b": {"image_tool": True}})
    assert ev[-1]["state"] == "FAILED" and ev[-1]["summary"].startswith("No real picture came back: B tried")


def test_mention_of_a_model_that_cant_make_pictures_says_so(tmp_path, monkeypatch):
    caps = {"a": {"enabled": True, "makes_images": False}, "b": {"enabled": True, "makes_images": True},
            "c": {"enabled": True, "makes_images": False}}
    ev = run_screens(tmp_path, monkeypatch, {"task": "@a make a picture of a cat", "direct": ["a"]}, caps)
    assert any("A can't make real pictures here. B can" in e.get("text", "") for e in ev)


def test_mention_asking_for_screens_gets_screens(tmp_path, monkeypatch):
    ev = run_screens(tmp_path, monkeypatch, {"task": "@c show me a mockup of the login screen", "direct": ["c"]})
    assert ev[-1]["state"] == "ANSWERED" and E.parse_screens(ev[-1]["final"])
    assert ev[-1]["summary"].startswith("Built by C")


def test_replies_are_not_forced_into_cards_and_never_svg_art(tmp_path, monkeypatch):
    log = tmp_path / "p.log"
    run_screens(tmp_path, monkeypatch, {"task": "plan a trip", "architect": "a"}, env={"FAKE_LOG": str(log)})
    draft = next(p for p in log.read_text().split("<<<END>>>") if "You are the architect" in p)
    assert "No table anywhere" not in draft and "Markdown table" in draft
    assert "Most answers need no choices block" in draft
    assert "marked svg" not in draft and "Never draw pictures as SVG art" in draft


def test_earlier_screens_html_stays_out_of_prompts(tmp_path, monkeypatch):
    log = tmp_path / "p.log"
    html = "<html><body>" + "x" * 5000 + "</body></html>"
    earlier = "Here.\n```screen\n" + html + "\n```\n"
    run_screens(tmp_path, monkeypatch, {"task": "plan a trip", "architect": "a", "context": earlier,
                                        "history": [{"who": "A", "text": earlier}]}, env={"FAKE_LOG": str(log)})
    text = log.read_text()
    assert "x" * 5000 not in text and "shown to the user as a picture" in text


def test_a_screen_follow_up_keeps_the_earlier_screens(tmp_path, monkeypatch):
    log = tmp_path / "p.log"
    earlier = "Here.\n```screen\n<html><body>ORDERS-SCREEN</body></html>\n```\n"
    run_screens(tmp_path, monkeypatch, {"task": "make the orders screen darker, show me the images", "architect": "a",
                                        "context": earlier, "history": [{"who": "A", "text": earlier}]},
                env={"FAKE_LOG": str(log)})
    prompt = next(p for p in log.read_text().split("<<<END>>>") if p.startswith("The user wants to see pictures"))
    assert prompt.count("ORDERS-SCREEN") == 1  # in the earlier result, not again in the history


def test_ui_images_in_a_code_project_chat_become_screens_from_the_real_files(tmp_path, monkeypatch):
    """Harsh's 'Create the ui images' in his app's chat: the scout reads the screen files for pictures (not for a
    screenshot pipeline), then the screens are built from the app's own HTML."""
    r = tmp_path / "repo"
    (r / "assets").mkdir(parents=True)
    (r / "assets" / "index.html").write_text("<style>.btn{background:#f5b400}</style><div class=btn>Ship</div>")
    subprocess.run(["git", "init", "-q", str(r)], check=True)
    subprocess.run(["git", "-C", str(r), "add", "."], check=True)
    subprocess.run(["git", "-C", str(r), "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "x"], check=True)
    log = tmp_path / "p.log"
    ev = run_screens(tmp_path, monkeypatch, {"task": "Create the ui images", "architect": "a", "repo": str(r)},
                     env={"FAKE_LOG": str(log)})
    prompts = log.read_text().split("<<<END>>>")
    scout = next(p for p in prompts if "First decide which files" in p)
    assert "no screenshot tool, browser or pipeline is needed" in scout
    screens = next(p for p in prompts if p.startswith("The user wants to see pictures of screens"))
    assert "background:#f5b400" in screens and "reuse their real markup" in screens
    assert any("Making pictures of the screens" in e.get("text", "") for e in ev)
    assert ev[-1]["state"] == "ANSWERED" and E.parse_screens(ev[-1]["final"])
    assert not [e for e in ev if e.get("kind") == "scout"]  # no planning talk in the chat for pictures
    assert any("read 1 screen file and is building the pictures" in e.get("text", "") for e in ev)


def test_whole_page_html_blocks_count_as_screens():
    t = "Here.\n```html\n<!doctype html><html><body>A</body></html>\n```\nand\n```html\n<div>snippet</div>\n```\n"
    out = E.as_screens(t)
    assert E.parse_screens(out) == ["<!doctype html><html><body>A</body></html>"]
    assert "```html\n<div>snippet</div>" in out  # a snippet stays code
    later = "```html\n<div>snippet</div>\n```\n```html\n<html><body>B</body></html>\n```\n"
    assert E.parse_screens(E.as_screens(later)) == ["<html><body>B</body></html>"]
