"""Council roles from Settings: who drafts, who reviews, each model's role line, and rules for every model."""
from illuminati import engine as E

from test_engine import run, done


def test_rules_go_first_in_the_instructions():
    r = E.with_rules({"task": "t", "instructions": "Project X", "rules": "Answer in bullets."})
    assert r["instructions"].startswith("Council rules (set by the user; follow them):\nAnswer in bullets.")
    assert r["instructions"].endswith("Project X")
    assert E.with_rules({"task": "t", "rules": "  "}) == {"task": "t", "rules": "  "}
    assert len(E.with_rules({"task": "t", "rules": "x" * 9000})["instructions"]) < E.RULES_MAX + 100


def test_role_line_only_for_its_own_model():
    req = {"roles": {"a": "Be the skeptic.", "b": ""}}
    assert E.role_prompt(req, "a", "P").startswith("Your role in this council (set by the user): Be the skeptic.")
    assert E.role_prompt(req, "b", "P") == "P" and E.role_prompt({}, "a", "P") == "P"


def test_picked_critics_only():
    assert E.pick_roles({"architect": "b", "critics": ["c"]}, ["a", "b", "c"]) == ("b", ["c"])
    assert E.pick_roles({"architect": "b"}, ["a", "b", "c"]) == ("b", ["a", "c"])  # none picked: all the others
    assert E.pick_roles({"architect": "x", "critics": ["x", "c"]}, ["a", "c"]) == ("a", ["c"])  # fail closed


def test_engine_sends_roles_and_rules(tmp_path):
    log = tmp_path / "prompts.log"
    ev = run(tmp_path, {"task": "plan a trip", "architect": "a", "critics": ["b"], "rules": "Say the cost first.",
                        "roles": {"a": "Keep it short.", "b": "Hunt for risks."}}, env_extra={"FAKE_LOG": str(log)})
    assert done(ev)["state"] == "CONVERGED"
    roles = next(e for e in ev if e.get("event") == "roles")
    assert roles["architect"] == "a" and roles["critics"] == ["b"]
    prompts = log.read_text().split("<<<END>>>")
    a_prompt = next(p for p in prompts if "You are the architect" in p)
    b_prompt = next(p for p in prompts if "a critic in a small council" in p)
    assert "Keep it short." in a_prompt and "Hunt for risks." not in a_prompt
    assert "Hunt for risks." in b_prompt and "Keep it short." not in b_prompt
    assert all("Say the cost first." in p for p in (a_prompt, b_prompt))
