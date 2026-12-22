"""Connectors: MCP tools run by Illuminati for a model, with your OK for anything not set to run on its own.
No network: the MCP transport is tested with a stub, the engine with a stub tool runner."""
import io
import json
import os
import stat
import sys

import pytest

from illuminati import connectors as C
from illuminati import engine as E


class Resp:
    def __init__(self, body, ctype="application/json", headers=None):
        self.body, self.headers = body.encode(), {"Content-Type": ctype, **(headers or {})}

    def read(self):
        return self.body

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


def server(tools, results, seen):
    """A stub MCP server: answers initialize, tools/list and tools/call."""
    def opener(req, timeout):
        body = json.loads(req.data)
        seen.append((body.get("method"), req.headers.get("Authorization"), req.headers.get("Mcp-session-id")))
        m = body.get("method")
        if m == "initialize":
            return Resp(json.dumps({"jsonrpc": "2.0", "id": body["id"], "result": {"protocolVersion": C.PROTOCOL}}),
                        headers={"Mcp-Session-Id": "s1"})
        if m == "notifications/initialized":
            return Resp("")
        if m == "tools/list":
            return Resp("event: message\ndata: " + json.dumps({"jsonrpc": "2.0", "id": body["id"],
                        "result": {"tools": tools}}) + "\n\n", "text/event-stream")
        if m == "tools/call":
            return Resp(json.dumps({"jsonrpc": "2.0", "id": body["id"], "result": results[body["params"]["name"]]}))
        raise AssertionError(m)
    return opener


@pytest.fixture
def home(tmp_path, monkeypatch):
    monkeypatch.setattr(C, "CONFIG", str(tmp_path / "connectors.json"))
    monkeypatch.setattr(C, "TOKEN_DIR", str(tmp_path / "tokens"))
    os.makedirs(tmp_path / "tokens")
    (tmp_path / "tokens" / "mail").write_text("tok-secret-123")
    C.save([{"id": "mail", "name": "Mail", "url": "https://mcp.example.com/mcp", "enabled": True,
             "tools": [{"name": "send", "mode": "off"}]}])
    return tmp_path


def test_list_keeps_your_choices_and_marks_read_only(home):
    seen = []
    tools = [{"name": "search", "description": "Find mail", "inputSchema": {"type": "object"},
              "annotations": {"readOnlyHint": True}}, {"name": "send", "description": "Send mail"}]
    C.refresh("mail", opener=server(tools, {}, seen))
    conn = C.load()[0]
    assert [t["name"] for t in conn["tools"]] == ["search", "send"]
    assert C.mode_of(conn, "search") == "auto" and C.mode_of(conn, "send") == "off"  # your earlier choice stays
    assert C.mode_of(conn, "nope") == "off"
    assert seen[0] == ("initialize", "Bearer tok-secret-123", None) and seen[-1][2] == "s1"
    assert stat.S_IMODE(os.stat(C.CONFIG).st_mode) == 0o600


def test_tools_need_ok_unless_read_only():
    conn = {"tools": [{"name": "a", "read_only": True}, {"name": "b"}, {"name": "c", "read_only": True, "mode": "ask"}]}
    assert [C.mode_of(conn, n) for n in "abc"] == ["auto", "ask", "ask"]


def test_call_returns_text_and_hides_the_token(home):
    res = {"search": {"content": [{"type": "text", "text": "3 mails; token tok-secret-123"},
                                  {"type": "image", "data": "x"}], "isError": False}}
    out = C.call_tool(C.load()[0], "search", {"q": "x"}, opener=server([], res, []))
    assert "3 mails" in out and "tok-secret-123" not in out and "(image returned, not shown)" in out


def test_only_https_and_a_clean_request_format():
    with pytest.raises(C.ConnectorError):
        C.check_url("http://mcp.example.com")
    assert C.parse_tool_request('```tool\n{"connector": "mail", "tool": "search", "arguments": {"q": 1}}\n```') == \
        {"connector": "mail", "tool": "search", "arguments": {"q": 1}}
    assert C.parse_tool_request("no tool") is None
    assert C.parse_tool_request('```tool\n{"connector": "mail", "tool": "x", "arguments": "rm"}\n```') is None


def test_catalog_leaves_out_tools_set_to_off():
    conns = [{"id": "m", "name": "Mail", "tools": [{"name": "search", "read_only": True, "description": "find"},
                                                  {"name": "delete", "mode": "off"}]}]
    cat = C.catalog_text(conns)
    assert '"search"' in cat and "delete" not in cat


# ---------- in the engine ----------

FAKE = r'''#!/usr/bin/env python3
import json, sys
p = sys.stdin.read()
me = sys.argv[1]
if "a critic in a small council" in p:
    print(json.dumps({"result": json.dumps({"verdict": "approved", "issues": [], "message": "ok"})}))
elif "Connector results so far" in p:
    print(json.dumps({"result": "Answer using: " + p.split("Connector results so far")[1][:200].replace("\n", " ")}))
elif "Tools:" in p:
    tool = "send" if "SEND" in p else "search"
    print(json.dumps({"result": "```tool\n" + json.dumps({"connector": "mail", "tool": tool, "arguments": {"q": "hi"}}) + "\n```"}))
else:
    print(json.dumps({"result": "Plain answer"}))
'''


def run_inproc(tmp_path, monkeypatch, req, calls):
    fake = tmp_path / "fake.py"
    fake.write_text(FAKE)
    fake.chmod(0o755)
    reg = {"models": [{"id": i, "name": i.upper(), "command": [sys.executable, str(fake), i], "prompt_via": "stdin"}
                      for i in ("a", "b")]}
    (tmp_path / "reg.json").write_text(json.dumps(reg))
    (tmp_path / "caps.json").write_text(json.dumps({i: {"enabled": True} for i in "ab"}))
    monkeypatch.setattr(E, "REGISTRY", str(tmp_path / "reg.json"))
    monkeypatch.setattr(E, "CAPS", str(tmp_path / "caps.json"))
    monkeypatch.setattr(C, "load", lambda path=None: [{"id": "mail", "name": "Mail", "url": "https://x.dev/mcp",
        "tools": [{"name": "search", "read_only": True, "description": "find"}, {"name": "send", "description": "send"}]}])

    def fake_call(conn, tool, args, opener=None):
        calls.append((tool, args))
        return f"RESULT-{tool}"
    monkeypatch.setattr(C, "call_tool", fake_call)
    events = []
    monkeypatch.setattr(E, "emit", lambda **o: events.append(o))
    E.run(req)
    return events


def test_read_only_tool_runs_and_the_answer_uses_it(tmp_path, monkeypatch):
    calls = []
    ev = run_inproc(tmp_path, monkeypatch, {"task": "check my mail", "architect": "a", "use_connectors": True}, calls)
    assert calls == [("search", {"q": "hi"})]
    assert any(e.get("event") == "note" and "is using Mail: search" in e.get("text", "") for e in ev)
    assert "RESULT-search" in ev[-1]["final"] and ev[-1]["state"] == "CONVERGED"


def test_a_tool_that_changes_things_waits_for_your_ok(tmp_path, monkeypatch):
    calls = []
    ev = run_inproc(tmp_path, monkeypatch, {"task": "SEND a reply", "architect": "a", "use_connectors": True}, calls)
    d = ev[-1]
    assert calls == [] and d["state"] == "NEEDS_DECISION"
    assert d["approval"] == {"connector": "mail", "connector_name": "Mail", "tool": "send", "arguments": {"q": "hi"},
                             "agent": "a"}


def test_allowed_call_runs_first_then_the_answer(tmp_path, monkeypatch):
    calls = []
    ev = run_inproc(tmp_path, monkeypatch, {"task": "plain question", "architect": "a", "use_connectors": True,
                    "approved_calls": [{"connector": "mail", "tool": "send", "arguments": {"to": "x"}}]}, calls)
    assert calls == [("send", {"to": "x"})] and "RESULT-send" in ev[-1]["final"]


def test_no_connectors_unless_asked_for(tmp_path, monkeypatch):
    calls = []
    ev = run_inproc(tmp_path, monkeypatch, {"task": "check my mail", "architect": "a"}, calls)
    assert calls == [] and ev[-1]["final"] == "Plain answer"
