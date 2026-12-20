"""Plug-and-play models: any registry entry can join the council, but only with safety tests for exactly that entry."""
import importlib.util
import json
import pathlib

from illuminati import engine as E

ASSET = pathlib.Path(__file__).resolve().parents[2] / "android/spike/app/src/main/assets/safety_tests.py"


def entry(**kw):
    base = {"id": "m", "name": "M", "command": ["m", "-p"], "install": "npm i -g m@1", "version": "1",
            "version_command": ["m", "--version"], "prompt_via": "stdin"}
    return {**base, **kw}


def test_fingerprint_changes_with_how_the_model_runs():
    e = entry()
    assert E.fingerprint(e) == E.fingerprint(dict(e, name="Renamed", color="#fff", council=False))
    for k, v in (("command", ["m"]), ("install", "x"), ("version", "2"), ("prompt_via", "arg"), ("effort_args", {"low": ["-q"]})):
        assert E.fingerprint(dict(e, **{k: v})) != E.fingerprint(e), k


def test_safety_tests_record_the_same_fingerprint():
    spec = importlib.util.spec_from_file_location("safety_tests_asset", ASSET)
    st = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(st)
    for e in (entry(), entry(command=["x", "{prompt}"], effort_args={"high": ["-e"]})):
        assert st.fingerprint(e) == E.fingerprint(e)


def test_usable_fails_closed():
    e = entry()
    ok = {"enabled": True, "fingerprint": E.fingerprint(e)}
    assert E.usable(e, ok)
    assert not E.usable(e, None)
    assert not E.usable(e, {"enabled": False, "fingerprint": E.fingerprint(e)})
    assert not E.usable(dict(e, command=["m", "--yolo"]), ok)          # edited after its tests
    assert not E.usable(dict(e, council=False), ok)                    # kept out of the council in Settings
    assert not E.usable(dict(e, kind="tool"), ok)
    assert E.usable(e, {"enabled": True})                              # built-in, tested before fingerprints
    assert not E.usable(dict(e, user=True), {"enabled": True})         # added or edited by you: needs new tests


def test_engine_uses_only_usable_models(tmp_path, monkeypatch):
    reg = {"models": [entry(id="a"), entry(id="b", user=True), entry(id="c", council=False), entry(id="d", user=True)]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    caps = {"a": {"enabled": True}, "b": {"enabled": True}, "c": {"enabled": True},
            "d": {"enabled": True, "fingerprint": E.fingerprint(entry(id="d", user=True))}}
    (tmp_path / "caps.json").write_text(json.dumps(caps))
    monkeypatch.setattr(E, "REGISTRY", str(tmp_path / "reg.json"))
    monkeypatch.setattr(E, "CAPS", str(tmp_path / "caps.json"))
    _, enabled = E.load_models()
    assert enabled == ["a", "d"]
