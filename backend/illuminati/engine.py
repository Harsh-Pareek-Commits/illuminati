"""The council debate engine. Standard library only, so it runs in the phone's runtime as is.

    python3 -m illuminati.engine  < request.json  > events (JSON lines)

Request: {"task": str, "instructions": str, "context": str, "mode": "quick|standard|deep",
          "architect": model id, "critics": [model ids]}   (all but "task" optional)

Flow: the architect drafts -> each critic reviews (strict JSON) -> if any P1/P2 issue, the
architect revises the whole answer -> critics re-check -> ... until every critic approves
(CONVERGED) or the mode's round limit (ROUND_LIMIT_REACHED).
Only models whose safety tests passed (~/.illuminati/capabilities.json "enabled") ever run.
Token saving: critics see the request and the current draft only (plus their own open issues),
never the whole conversation; the architect gets the draft and the open issues only.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

from .budget import LIMITS, Budget, BudgetExceeded, Mode
from .states import RunState

REGISTRY = os.environ.get("ILLUMINATI_REGISTRY", "/opt/illuminati/models.json")
CAPS = os.path.join(os.path.expanduser("~"), ".illuminati/capabilities.json")
CALL_TIMEOUT = int(os.environ.get("ILLUMINATI_CALL_TIMEOUT", "600"))
MAX_ISSUES = 5
NETWORK = [r"ENOTFOUND", r"ECONNREFUSED", r"ECONNRESET", r"network is unreachable",
           r"temporary failure in name resolution", r"getaddrinfo"]


def emit(**obj):
    sys.stdout.write(json.dumps(obj) + "\n")
    sys.stdout.flush()


class CallError(Exception):
    def __init__(self, kind, message):
        super().__init__(message)
        self.kind = kind  # auth | quota | network | timeout | other


# ---------- models ----------

def load_models():
    with open(REGISTRY, encoding="utf-8") as f:
        reg = {m["id"]: m for m in json.load(f)["models"]}
    try:
        with open(CAPS, encoding="utf-8") as f:
            caps = json.load(f)
    except (OSError, ValueError):
        caps = {}
    enabled = [mid for mid in reg if caps.get(mid, {}).get("enabled") is True]  # fail closed
    return reg, enabled


def pick_roles(req, enabled):
    arch = req.get("architect")
    if arch not in enabled:
        arch = enabled[0] if enabled else None
    critics = [c for c in (req.get("critics") or enabled) if c in enabled and c != arch]
    return arch, critics


def extract_text(stdout):
    """The model's answer from its CLI output (JSON envelope, JSON lines, or plain text)."""
    s = stdout.strip()
    try:
        doc = json.loads(s)
        if isinstance(doc, dict):
            for k in ("result", "response", "text", "content"):
                if isinstance(doc.get(k), str):
                    return doc[k]
    except ValueError:
        pass
    last = None
    for line in s.splitlines():
        line = line.strip()
        if not line.startswith("{"):
            continue
        try:
            ev = json.loads(line)
        except ValueError:
            continue
        found = _agent_text(ev)
        if found is not None:
            last = found
    return last if last is not None else s


def _agent_text(ev):
    """Text of an agent-message event at any depth (e.g. Codex JSONL), else None."""
    if isinstance(ev, dict):
        if "agent_message" in str(ev.get("type", "")):
            for k in ("text", "message"):
                if isinstance(ev.get(k), str):
                    return ev[k]
        for k in ("result", "response"):
            if isinstance(ev.get(k), str) and ev.get("type") in ("result", None):
                return ev[k]
        for v in ev.values():
            t = _agent_text(v)
            if t is not None:
                return t
    if isinstance(ev, list):
        for v in ev:
            t = _agent_text(v)
            if t is not None:
                return t
    return None


def call_model(entry, prompt):
    argv = list(entry["command"])
    argv = [prompt if a == "{prompt}" else a for a in argv] if "{prompt}" in argv else argv + [prompt]
    work = tempfile.mkdtemp(prefix="council-")  # empty folder: nothing to read or change
    t0 = time.time()
    try:
        p = subprocess.run(argv, cwd=work, capture_output=True, text=True, timeout=CALL_TIMEOUT,
                           stdin=subprocess.DEVNULL)
    except subprocess.TimeoutExpired as e:
        raise CallError("timeout", f"no answer in {CALL_TIMEOUT} s") from e
    except OSError as e:
        raise CallError("other", str(e)) from e
    finally:
        shutil.rmtree(work, ignore_errors=True)
    out = (p.stdout or "") + (p.stderr or "")
    if p.returncode != 0:
        for kind, pats in (("auth", entry.get("auth_error_patterns", [])),
                           ("quota", entry.get("quota_error_patterns", [])), ("network", NETWORK)):
            if any(re.search(x, out, re.IGNORECASE) for x in pats):
                raise CallError(kind, out[-300:])
        raise CallError("other", out[-300:])
    try:  # some CLIs exit 0 but report the failure inside their JSON envelope
        env = json.loads(p.stdout or "")
    except ValueError:
        env = None
    if isinstance(env, dict) and (env.get("is_error") is True
                                  or env.get("status") not in (None, "SUCCESS", "success")):
        detail = str(env.get("error") or env.get("result") or env.get("status"))
        for kind, pats in (("auth", entry.get("auth_error_patterns", [])),
                           ("quota", entry.get("quota_error_patterns", []))):
            if any(re.search(x, detail, re.IGNORECASE) for x in pats):
                raise CallError(kind, detail[-300:])
        raise CallError("other", detail[-300:])
    text = extract_text(p.stdout or "").strip()
    if not text:
        raise CallError("other", "empty answer")
    return text, time.time() - t0


# ---------- reviews ----------

def parse_review(text):
    """Strict review: exactly one JSON object with a valid verdict and issues. Raises ValueError."""
    cleaned = re.sub(r"```(?:json)?", "", text)
    dec, found, i = json.JSONDecoder(), [], 0
    while i < len(cleaned):
        if cleaned[i] == "{":
            try:
                obj, end = dec.raw_decode(cleaned, i)
                if isinstance(obj, dict):
                    found.append(obj)
                i = end
                continue
            except ValueError:
                pass
        i += 1
    if len(found) != 1:
        raise ValueError(f"expected one JSON object, found {len(found)}")
    r = found[0]
    if r.get("verdict") not in ("approved", "changes_required"):
        raise ValueError("verdict must be approved or changes_required")
    issues = r.get("issues", [])
    if not isinstance(issues, list):
        raise ValueError("issues must be a list")
    clean = []
    for it in issues[:MAX_ISSUES]:
        if not isinstance(it, dict) or it.get("severity") not in ("P1", "P2", "P3") \
                or not isinstance(it.get("problem"), str):
            raise ValueError("each issue needs severity P1/P2/P3 and a problem")
        clean.append({"severity": it["severity"], "problem": it["problem"][:500],
                      "fix": str(it.get("fix", ""))[:500]})
    blocking = [i for i in clean if i["severity"] in ("P1", "P2")]
    verdict = "changes_required" if blocking else "approved"  # the issues decide, not the label
    return {"verdict": verdict, "issues": clean}


# ---------- prompts ----------

def p_draft(req):
    parts = ["You are the architect in a council of AI models. Other models will review your answer.",
             "Write the complete, concrete answer to the request. Use Markdown. No preamble."]
    if req.get("instructions"):
        parts.append("Project instructions:\n" + req["instructions"])
    if req.get("context"):
        parts.append("Earlier result in this chat (for context):\n" + req["context"][-6000:])
    parts.append("Request:\n" + req["task"])
    return "\n\n".join(parts)


def p_review(req, draft, version, open_issues):
    parts = ["You are a critic in a council of AI models. Review the draft answer to the request.",
             "Report only real problems: errors, unsafe advice, missed requirements, clearly better options.",
             "P1 = wrong or unsafe, P2 = important gap, P3 = minor. At most 5 issues."]
    if req.get("instructions"):
        parts.append("Project instructions:\n" + req["instructions"])
    parts.append("Request:\n" + req["task"])
    parts.append(f"Draft (version {version}):\n" + draft)
    if open_issues:
        parts.append("Your issues from the last round; check whether each is now fixed:\n"
                     + "\n".join(f"- [{i['severity']}] {i['problem']}" for i in open_issues))
    parts.append('Reply with ONLY one JSON object, no other text: {"verdict": "approved" or '
                 '"changes_required", "issues": [{"severity": "P1|P2|P3", "problem": "...", "fix": "..."}]}. '
                 'Approve when there is no P1 or P2 issue.')
    return "\n\n".join(parts)


def p_revise(req, draft, issues):
    lines = "\n".join(f"- [{i['severity']}] ({i['by']}) {i['problem']} Fix: {i['fix']}" for i in issues)
    parts = ["You are the architect. Critics reviewed your answer. Rewrite the COMPLETE answer, fixing every "
             "P1 and P2 issue, and P3 issues where cheap. If you reject an issue, keep your version and add "
             "one line per rejected issue at the end under 'Not changed:'. Return only the answer, Markdown."]
    if req.get("instructions"):
        parts.append("Project instructions:\n" + req["instructions"])
    parts.append("Request:\n" + req["task"])
    parts.append("Your current answer:\n" + draft)
    parts.append("Issues:\n" + lines)
    return "\n\n".join(parts)


# ---------- run ----------

def run(req):
    reg, enabled = load_models()
    arch, critics = pick_roles(req, enabled)
    if not arch:
        return finish(RunState.FAILED, None, "No model has passed the safety tests yet. Open Settings.")
    mode = Mode(req.get("mode", "standard"))
    limits = LIMITS[mode]
    critics = critics[:limits.critics]
    budget = Budget(mode, software=False)
    name = lambda mid: reg[mid]["name"]
    emit(event="roles", architect=arch, critics=critics, mode=mode.value)

    def call(mid, prompt, what):
        budget.charge_call()
        emit(event="thinking", agent=mid, name=name(mid), what=what)
        return call_model(reg[mid], prompt)

    try:
        draft, secs = call(arch, p_draft(req), "drafting")
    except (CallError, BudgetExceeded) as e:
        return fail_from(e, None, arch, name)
    version = 1
    emit(event="message", agent=arch, name=name(arch), role="architect", kind="draft",
         version=version, text=draft, seconds=round(secs, 1))
    if not critics:
        return finish(RunState.PARTIAL_REVIEW, draft, "No critic is enabled, so this answer wasn't reviewed.")

    open_by = {c: [] for c in critics}
    failed_critics = set()
    for rnd in range(1, limits.max_rounds + 1):
        round_issues = []
        for c in critics:
            if c in failed_critics:
                continue
            review = None
            prompt = p_review(req, draft, version, open_by[c])
            for attempt in range(2):
                try:
                    text, secs = call(c, prompt, f"reviewing version {version}")
                    review = parse_review(text)
                    break
                except ValueError as e:
                    if attempt == 0:
                        try:
                            budget.charge_retry()
                        except BudgetExceeded:
                            break
                        prompt += f"\n\nYour last reply was rejected ({e}). Reply with the JSON object only."
                except CallError as e:
                    if e.kind in ("auth", "quota"):
                        return fail_from(e, draft, c, name)
                    break
                except BudgetExceeded:
                    return finish(RunState.ROUND_LIMIT_REACHED, draft, "Call budget used up.")
            if review is None:
                failed_critics.add(c)
                emit(event="note", text=f"{name(c)} couldn't give a valid review and was left out.")
                continue
            open_by[c] = [i for i in review["issues"] if i["severity"] in ("P1", "P2")]
            round_issues += [dict(i, by=name(c)) for i in review["issues"]]
            emit(event="message", agent=c, name=name(c), role="critic", kind="review", version=version,
                 verdict=review["verdict"], issues=review["issues"], seconds=round(secs, 1))
        active = [c for c in critics if c not in failed_critics]
        if not active:
            return finish(RunState.PARTIAL_REVIEW, draft, "No critic could review the answer.")
        if not any(open_by[c] for c in active):
            state = RunState.CONVERGED if not failed_critics else RunState.PARTIAL_REVIEW
            return finish(state, draft, f"All critics approved version {version}.")
        if rnd == limits.max_rounds:
            return finish(RunState.ROUND_LIMIT_REACHED, draft,
                          f"Round limit reached with open issues on version {version}.")
        try:
            draft, secs = call(arch, p_revise(req, draft, round_issues), f"revising to version {version + 1}")
        except BudgetExceeded:
            return finish(RunState.ROUND_LIMIT_REACHED, draft, "Call budget used up.")
        except CallError as e:
            return fail_from(e, draft, arch, name)
        version += 1
        emit(event="message", agent=arch, name=name(arch), role="architect", kind="revision",
             version=version, text=draft, seconds=round(secs, 1))
    return finish(RunState.ROUND_LIMIT_REACHED, draft, "Round limit reached.")


def fail_from(e, draft, mid, name):
    if isinstance(e, BudgetExceeded):
        return finish(RunState.ROUND_LIMIT_REACHED, draft, str(e))
    state = {"auth": RunState.PAUSED_AUTH, "quota": RunState.PAUSED_QUOTA}.get(e.kind, RunState.FAILED)
    msg = {"auth": f"{name(mid)} needs signing in again (Settings).",
           "quota": f"{name(mid)} hit its plan limit. Try later."}.get(e.kind, f"{name(mid)} failed: {e}")
    return finish(state, draft, msg)


def finish(state, final, summary):
    emit(event="done", state=state.value, final=final, summary=summary)
    return state


def main():
    req = json.load(sys.stdin)
    if not str(req.get("task", "")).strip():
        finish(RunState.FAILED, None, "Empty request.")
        return
    run(req)


if __name__ == "__main__":
    main()
