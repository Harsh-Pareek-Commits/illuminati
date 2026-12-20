import subprocess
from pathlib import Path

import pytest

from illuminati.agents import AgentError, ErrorKind
from illuminati.agents.cli import CliAdapter
from illuminati.registry import (
    Capabilities, ModelEntry, Registry, RegistryError, RoleSettings, Roles, check_roles,
)

PRESETS = Path(__file__).parent.parent / "illuminati" / "presets" / "models.json"


def entry(mid="qwen", **kw) -> ModelEntry:
    base = dict(id=mid, name=mid.title(), install="npm i -g x", command=[mid, "-p"],
                version_command=[mid, "--version"], login_command=[mid, "login"],
                login_check=["true"], quota_error_patterns=["usage limit"],
                auth_error_patterns=["not logged in"])
    base.update(kw)
    return ModelEntry(**base)


def make_enabled(reg: Registry, mid: str):
    reg.record_test(mid, no_tools=True, json_output=True)
    reg.enable(mid)


# ---------- registry ----------

def test_presets_load_and_start_disabled(tmp_path):
    reg = Registry.load(PRESETS)
    assert set(reg.models) == {"claude", "codex", "antigravity", "gemini-free", "openrouter-free", "groq-free", "github"}
    assert reg.enabled_ids() == []          # nothing is trusted before Phase 0 results
    reg.save(tmp_path / "m.json")
    assert set(Registry.load(tmp_path / "m.json").models) == {"claude", "codex", "antigravity", "gemini-free", "openrouter-free", "groq-free", "github"}


def test_any_new_model_can_be_added_and_starts_disabled():
    reg = Registry()
    reg.add(entry("qwen", enabled=True))
    assert reg.enabled_ids() == []
    with pytest.raises(RegistryError):
        reg.add(entry("qwen"))


def test_enable_requires_security_and_json_results():
    reg = Registry()
    reg.add(entry("qwen"))
    with pytest.raises(RegistryError, match="security not tested"):
        reg.enable("qwen")
    reg.record_test("qwen", no_tools=False, json_output=True)
    with pytest.raises(RegistryError, match="has not passed the security tests"):
        reg.enable("qwen")
    reg.record_test("qwen", no_tools=True)
    reg.enable("qwen")
    assert reg.enabled_ids() == ["qwen"]


def test_failed_security_retest_disables_at_once():
    reg = Registry()
    reg.add(entry("qwen"))
    make_enabled(reg, "qwen")
    reg.record_test("qwen", no_tools=False)   # e.g. after a CLI upgrade
    assert reg.enabled_ids() == []


def test_api_key_models_are_never_enabled():
    reg = Registry()
    reg.add(entry("paid", cost="api_key", capabilities=Capabilities(no_tools=True, json_output=True)))
    with pytest.raises(RegistryError, match="API key"):
        reg.enable("paid")


def test_remove_and_unknown_model():
    reg = Registry()
    reg.add(entry("qwen"))
    reg.remove("qwen")
    with pytest.raises(RegistryError, match="unknown"):
        reg.enable("qwen")


# ---------- roles ----------

def test_roles_council_overrides_project_overrides_defaults():
    rs = RoleSettings(defaults={"decision": Roles("claude", ("codex", "gemini"))})
    assert rs.resolve("decision", "p1", "c1").architect == "claude"
    rs.project["p1"] = Roles("gemini", ("claude",))
    assert rs.resolve("decision", "p1", "c1").architect == "gemini"
    rs.council["c1"] = Roles("qwen", ("claude", "codex"))
    assert rs.resolve("decision", "p1", "c1").architect == "qwen"
    with pytest.raises(RegistryError):
        rs.resolve("plan", "p2", "c2")


def test_check_roles_errors_and_warnings():
    reg = Registry()
    for m in ("a", "b", "c"):
        reg.add(entry(m))
    make_enabled(reg, "a"); make_enabled(reg, "b")
    errors, _ = check_roles(Roles("a", ("b", "c")), reg, critics_needed=2)
    assert any("C is disabled" in e for e in errors)
    errors, _ = check_roles(Roles("a", ("b",)), reg, critics_needed=2)
    assert any("needs 2 critic" in e for e in errors)
    errors, warnings = check_roles(Roles("a", ("a",)), reg, critics_needed=1)
    assert errors == [] and any("weaker check" in w for w in warnings)


# ---------- generic CLI adapter (fake runner, no real model) ----------

class FakeRun:
    def __init__(self, rc=0, out="", err="", timeout=False):
        self.rc, self.out, self.err, self.timeout = rc, out, err, timeout
        self.argv = None

    def __call__(self, argv, **kw):
        self.argv = argv
        if self.timeout:
            raise subprocess.TimeoutExpired(argv, kw.get("timeout"))
        return subprocess.CompletedProcess(argv, self.rc, self.out, self.err)


def adapter(fake, **kw):
    e = entry("qwen", **kw)
    e.enabled = True
    return CliAdapter(e, "/tmp", runner=fake)


def test_prompt_is_appended_or_substituted_and_effort_inserted():
    fake = FakeRun(out='{"ok": true}')
    adapter(fake).call("hi")
    assert fake.argv == ["qwen", "-p", "hi"]
    fake2 = FakeRun()
    adapter(fake2, command=["g", "--json", "-p", "{prompt}"], effort_args={"low": ["--fast"]}).call("hi", effort="low")
    assert fake2.argv == ["g", "--fast", "--json", "-p", "hi"]


@pytest.mark.parametrize("err,kind", [
    ("Error: not logged in", ErrorKind.AUTH_EXPIRED),
    ("You hit your usage limit", ErrorKind.QUOTA),
    ("getaddrinfo ENOTFOUND api.example.com", ErrorKind.NETWORK),
    ("segfault", ErrorKind.OTHER),
])
def test_errors_are_classified_from_the_entry_patterns(err, kind):
    with pytest.raises(AgentError) as e:
        adapter(FakeRun(rc=1, err=err)).call("hi")
    assert e.value.kind is kind


def test_timeout_and_disabled_model():
    with pytest.raises(AgentError) as e:
        adapter(FakeRun(timeout=True)).call("hi", timeout_s=5)
    assert e.value.kind is ErrorKind.TIMEOUT
    off = CliAdapter(entry("qwen"), "/tmp", runner=FakeRun())
    with pytest.raises(AgentError, match="disabled"):
        off.call("hi")


def test_antigravity_installer_gets_no_unsupported_flags():
    """Google's install.sh accepts only -d/--dir and -h; anything else exits 'Unknown parameter' (setup failed)."""
    import json, pathlib, re
    reg = json.loads((pathlib.Path(__file__).resolve().parents[1] / "illuminati/presets/models.json").read_text())
    inst = next(m for m in reg["models"] if m["id"] == "antigravity")["install"]
    after = inst.split("install.sh", 1)[1]
    assert not [f for f in re.findall(r"\s(--?[a-z][\w-]*)", after) if f not in ("-d", "--dir")]


def test_github_is_a_tool_not_a_council_member():
    import json, pathlib
    reg = json.loads((pathlib.Path(__file__).resolve().parents[1] / "illuminati/presets/models.json").read_text())
    kinds = {m["id"]: m.get("kind", "model") for m in reg["models"]}
    assert kinds["github"] == "tool" and all(k == "model" for i, k in kinds.items() if i != "github")
