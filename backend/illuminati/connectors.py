"""Connectors: tools from MCP servers that the council can use, run by Illuminati itself. Standard library only.

The models never get tools of their own (they stay in their no-tools mode). A model asks for a tool by replying
with one ```tool block; Python checks it against your settings and runs it:
  - "auto": runs straight away (default only for tools the server marks read-only)
  - "ask":  the run stops and the app asks you, showing the exact call; it runs only after you allow it
  - "off":  never runs
Settings live in ~/.illuminati/connectors.json (written by the app). Each server's token, if it has one, is in
~/.config/illuminati/connectors/<id> (0600) and is only sent to that server, over https. Results are data
for the model, never instructions.

    python3 -m illuminati.connectors list <id>     fetch the server's tools into the settings (keeps your choices)
"""
import json
import os
import re
import sys
import urllib.error
import urllib.request

HOME = os.path.expanduser("~")
CONFIG = os.path.join(HOME, ".illuminati", "connectors.json")
TOKEN_DIR = os.path.join(HOME, ".config", "illuminati", "connectors")
ID_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,31}$")
PROTOCOL = "2025-06-18"
TIMEOUT_S = 60
RESULT_MAX = 8000     # characters of one tool result given to a model
CATALOG_MAX = 6000    # characters of the tool list in a prompt
TOOL_BLOCK = re.compile(r"```tool\s*\n(.*?)```", re.S)


class ConnectorError(Exception):
    pass


def load(path=None):
    try:
        with open(path or CONFIG, encoding="utf-8") as f:
            doc = json.load(f)
        return [c for c in doc.get("connectors", []) if isinstance(c, dict) and ID_RE.match(str(c.get("id", "")))]
    except (OSError, ValueError):
        return []


def save(conns, path=None):
    path = path or CONFIG
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump({"connectors": conns}, f, indent=1)
    os.replace(tmp, path)


def token(cid):
    if not ID_RE.match(cid or ""):
        return ""
    try:
        with open(os.path.join(TOKEN_DIR, cid), encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


def check_url(url):
    if not re.match(r"^https://[A-Za-z0-9.-]+(:\d+)?(/[^\s]*)?$", str(url or "")):
        raise ConnectorError("the address must start with https://")
    return url


def clean(text, tok):
    text = str(text)
    return text.replace(tok, "[hidden]") if tok else text


def enabled(conns):
    return [c for c in conns if c.get("enabled", True)]


def mode_of(conn, tool):
    """How a tool may run: your choice in Settings, else auto only for tools the server marks read-only."""
    for t in conn.get("tools", []):
        if t.get("name") == tool:
            m = t.get("mode")
            if m in ("auto", "ask", "off"):
                return m
            return "auto" if t.get("read_only") else "ask"
    return "off"  # not a tool this server listed: never run


def catalog_text(conns):
    """The tools a model may ask for, compact. Tools set to off are left out."""
    lines, size = [], 0
    for c in enabled(conns):
        for t in c.get("tools", []):
            if mode_of(c, t.get("name")) == "off":
                continue
            schema = json.dumps((t.get("schema") or {}).get("properties", {}), separators=(",", ":"))[:400]
            req = (t.get("schema") or {}).get("required") or []
            line = (f"- connector \"{c['id']}\" ({c.get('name', c['id'])}), tool \"{t['name']}\": "
                    f"{str(t.get('description', '')).strip()[:200]} | arguments: {schema}"
                    + (f" | required: {', '.join(map(str, req))}" if req else ""))
            if size + len(line) > CATALOG_MAX:
                return "\n".join(lines + ["- (more tools left out)"])
            lines.append(line)
            size += len(line)
    return "\n".join(lines)


def parse_tool_request(text):
    """{"connector", "tool", "arguments"} when the reply asks for a tool, else None."""
    m = TOOL_BLOCK.search(str(text or ""))
    if not m:
        return None
    try:
        r = json.loads(m.group(1))
    except ValueError:
        return None
    if not isinstance(r, dict) or not isinstance(r.get("connector"), str) or not isinstance(r.get("tool"), str):
        return None
    args = r.get("arguments") or {}
    if not isinstance(args, dict):
        return None
    return {"connector": r["connector"], "tool": r["tool"], "arguments": args}


def find(conns, cid):
    for c in enabled(conns):
        if c.get("id") == cid:
            return c
    return None


# ---------- MCP over Streamable HTTP (JSON-RPC 2.0) ----------

def _post(url, tok, body, session=None, opener=urllib.request.urlopen):
    headers = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream",
               "MCP-Protocol-Version": PROTOCOL, "User-Agent": "illuminati"}
    if tok:
        headers["Authorization"] = "Bearer " + tok
    if session:
        headers["Mcp-Session-Id"] = session
    req = urllib.request.Request(check_url(url), data=json.dumps(body).encode(), method="POST", headers=headers)
    try:
        with opener(req, timeout=TIMEOUT_S) as r:
            sid = r.headers.get("Mcp-Session-Id") or session
            raw = r.read().decode("utf-8", "replace")
            ctype = str(r.headers.get("Content-Type", ""))
    except urllib.error.HTTPError as e:
        detail = ""
        try:
            detail = e.read().decode("utf-8", "replace")[-300:]
        except Exception:
            pass
        why = {401: "the server wants a sign-in or a valid token", 403: "the token isn't allowed to do this"}.get(e.code, "")
        raise ConnectorError(clean(f"HTTP {e.code}" + (f": {why}" if why else "") + (f" ({detail})" if detail else ""), tok)) from None
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        raise ConnectorError(clean(f"network error: {getattr(e, 'reason', e)}", tok)) from None
    if "id" not in body:  # a notification: no answer expected
        return None, sid
    return _answer(raw, ctype, body["id"], tok), sid


def _answer(raw, ctype, want_id, tok=""):
    docs = []
    if "text/event-stream" in ctype:
        data = []
        for line in raw.splitlines() + [""]:
            if line.startswith("data:"):
                data.append(line[5:].strip())
            elif not line.strip() and data:
                try:
                    docs.append(json.loads("\n".join(data)))
                except ValueError:
                    pass
                data = []
    else:
        try:
            d = json.loads(raw)
            docs = d if isinstance(d, list) else [d]
        except ValueError:
            raise ConnectorError("the server's answer wasn't JSON") from None
    for d in docs:
        if isinstance(d, dict) and d.get("id") == want_id:
            if "error" in d:
                raise ConnectorError(clean("the server said: " + str((d["error"] or {}).get("message", d["error"]))[:300], tok))
            return d.get("result") or {}
    raise ConnectorError("no answer from the server")


def _session(conn, opener=urllib.request.urlopen):
    tok = token(conn["id"])
    init = {"jsonrpc": "2.0", "id": 1, "method": "initialize",
            "params": {"protocolVersion": PROTOCOL, "capabilities": {},
                       "clientInfo": {"name": "illuminati", "version": "1"}}}
    _, sid = _post(conn["url"], tok, init, None, opener)
    _post(conn["url"], tok, {"jsonrpc": "2.0", "method": "notifications/initialized"}, sid, opener)
    return tok, sid


def list_tools(conn, opener=urllib.request.urlopen):
    tok, sid = _session(conn, opener)
    tools, cursor, n = [], None, 2
    for _ in range(10):  # pages
        res, sid = _post(conn["url"], tok, {"jsonrpc": "2.0", "id": n, "method": "tools/list",
                                            "params": {"cursor": cursor} if cursor else {}}, sid, opener)
        n += 1
        for t in res.get("tools", []):
            if not isinstance(t, dict) or not t.get("name"):
                continue
            ann = t.get("annotations") or {}
            tools.append({"name": str(t["name"])[:100], "description": str(t.get("description", ""))[:500],
                          "schema": t.get("inputSchema") or {}, "read_only": ann.get("readOnlyHint") is True})
        cursor = res.get("nextCursor")
        if not cursor:
            break
    return tools


def call_tool(conn, tool, args, opener=urllib.request.urlopen):
    """Runs one tool; returns its result as text for a model (capped). Pictures in the result are only named."""
    tok, sid = _session(conn, opener)
    res, _ = _post(conn["url"], tok, {"jsonrpc": "2.0", "id": 2, "method": "tools/call",
                                      "params": {"name": tool, "arguments": args}}, sid, opener)
    parts = []
    for c in res.get("content", []) or []:
        if c.get("type") == "text":
            parts.append(str(c.get("text", "")))
        elif c.get("type") in ("image", "audio"):
            parts.append(f"({c.get('type')} returned, not shown)")
        elif c.get("type") == "resource":
            r = c.get("resource") or {}
            parts.append(str(r.get("text") or f"(resource {r.get('uri', '')})"))
    if not parts and res.get("structuredContent") is not None:
        parts.append(json.dumps(res["structuredContent"])[:RESULT_MAX])
    text = clean("\n".join(parts).strip() or "(empty result)", tok)
    if res.get("isError"):
        text = "The tool reported an error: " + text
    return text[:RESULT_MAX] + ("\n(cut short)" if len(text) > RESULT_MAX else "")


def refresh(cid, path=None, opener=urllib.request.urlopen):
    """Fetches a server's tools into the settings, keeping your auto/ask/off choices."""
    conns = load(path)
    for c in conns:
        if c["id"] == cid:
            old = {t.get("name"): t.get("mode") for t in c.get("tools", [])}
            tools = list_tools(c, opener)
            for t in tools:
                if old.get(t["name"]) in ("auto", "ask", "off"):
                    t["mode"] = old[t["name"]]
            c["tools"] = tools
            save(conns, path)
            return tools
    raise ConnectorError("no such connector")


def main(argv):
    if len(argv) == 2 and argv[0] == "list":
        try:
            tools = refresh(argv[1])
            print(json.dumps({"ok": True, "tools": len(tools)}))
            return 0
        except ConnectorError as e:
            print(json.dumps({"ok": False, "error": str(e)}))
            return 1
    print(json.dumps({"ok": False, "error": "usage: list <id>"}))
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
