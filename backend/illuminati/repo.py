"""Repo mode: give the council a project's code as text, and apply the architect's edits safely.

The models never get tools. They read file contents pasted into the prompt and answer with edit blocks:

    <<<EDIT path/from/repo/root
    <<<<<<< SEARCH
    exact existing lines
    =======
    new lines
    >>>>>>> REPLACE
    >>>

    <<<NEW path/to/new_file
    full content
    >>>

    <<<DELETE path/to/file>>>

Python applies them inside the repo copy on its own branch, refusing any path outside the repo or in .git.
Standard library only (runs in the phone's runtime). Also a small CLI for the app: clone, pull, push, pr.
"""
import json
import os
import re
import subprocess
import sys

DOCS = ["AGENTS.md", "CLAUDE.md", "README.md", "docs/STATE.md", "docs/PROJECT_MAP.md", "docs/DEV_RULES.md",
        "docs/DECISIONS.md", "docs/ARCHITECTURE.md"]
DOC_MAX = 8000
DOCS_TOTAL = 24000
TREE_MAX = 1500
TREE_CHARS = 30_000
FILES_MAX = 120_000       # characters of code given to the architect per call
FILE_MAX = 40_000         # one file longer than this is cut (the model is told)
DIFF_MAX = 60_000
SENSITIVE = (".github/", "gradle", "build.gradle", "settings.gradle", "AndroidManifest.xml", ".gitignore",
             "proguard", "keystore", ".jks", "secrets", ".env")

BLOCK = re.compile(r"^<<<(EDIT|NEW) (\S.*?)\s*$\n(.*?)^>>>\s*$", re.M | re.S)
DELETE = re.compile(r"^<<<DELETE (\S.*?)>>>\s*$", re.M)
PAIR = re.compile(r"^<<<<<<< SEARCH\s*$\n(.*?)^=======\s*$\n(.*?)^>>>>>>> REPLACE\s*$", re.M | re.S)


class EditError(Exception):
    pass


def git(repo, *args, check=True):
    p = subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True)
    if check and p.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)}: {p.stderr.strip()[-400:]}")
    return p.stdout


# ---------- context for the models ----------

def docs(repo):
    out, total = [], 0
    for d in DOCS:
        p = os.path.join(repo, d)
        if os.path.isfile(p) and total < DOCS_TOTAL:
            with open(p, encoding="utf-8", errors="replace") as f:
                text = f.read()[:DOC_MAX]
            total += len(text)
            out.append(f"--- {d} ---\n{text}")
    return "\n\n".join(out)


def tree(repo):
    files = git(repo, "ls-files").splitlines()
    lines = []
    for f in files[:TREE_MAX]:
        try:
            lines.append(f"{f} ({os.path.getsize(os.path.join(repo, f))} B)")
        except OSError:
            continue
    if len(files) > TREE_MAX:
        lines.append(f"... and {len(files) - TREE_MAX} more files")
    text = "\n".join(lines)
    if len(text) > TREE_CHARS:
        text = text[:TREE_CHARS].rsplit("\n", 1)[0] + "\n... (list cut)"
    return text


def git_summary(repo):
    """Branch, remote (credentials stripped), status and recent commits, for questions about the repo."""
    def q(*a):
        return git(repo, *a, check=False).strip()
    remote = re.sub(r"https://[^@/\s]+@", "https://", q("remote", "-v"))
    status = q("status", "--short")
    return "\n".join([
        f"Repo folder on the phone: {repo}",
        f"Current branch: {q('rev-parse', '--abbrev-ref', 'HEAD')} (default: {default_branch(repo)})",
        "Remotes:\n" + (remote or "(none)"),
        "Uncommitted changes:\n" + (status[:1500] or "(none)"),
        "Recent commits:\n" + q("log", "-8", "--format=%h %ad %s", "--date=short"),
    ])


def parse_read_request(text):
    """A direct reply that only asks for files: a line 'READ: a.kt, b.kt'. Returns the paths or []."""
    m = re.match(r"\s*READ:\s*(.+?)\s*$", text.strip(), re.S)
    if not m or "\n" in m.group(1).strip():
        return []
    return [p.strip().strip("`") for p in m.group(1).split(",") if p.strip()][:8]


def file_bundle(repo, paths, budget=FILES_MAX):
    """Contents of the chosen files, within the size limits. Returns (text, list of included paths)."""
    out, used, total = [], [], 0
    for p in paths:
        try:
            full = safe_path(repo, p)
        except EditError:
            continue
        if not os.path.isfile(full):
            continue
        with open(full, encoding="utf-8", errors="replace") as f:
            text = f.read()
        if "\x00" in text[:2000]:
            continue  # binary
        cut = len(text) > min(FILE_MAX, budget)
        text = text[:min(FILE_MAX, budget)]
        if total + len(text) > budget:
            break
        total += len(text)
        used.append(p)
        out.append(f"=== {p}{' (cut: first ' + str(FILE_MAX) + ' characters)' if cut else ''} ===\n{text}")
    return "\n\n".join(out), used


def parse_file_list(text):
    """The architect's scouting reply: {"files": [...], "message": "..."}."""
    m = re.search(r"\{.*\}", re.sub(r"```(?:json)?", "", text), re.S)
    if not m:
        raise ValueError("no JSON object")
    obj = json.loads(m.group(0))
    files = obj.get("files")
    if not isinstance(files, list) or not all(isinstance(f, str) for f in files):
        raise ValueError("files must be a list of paths")
    return [f.strip() for f in files][:20], str(obj.get("message", ""))[:800]


# ---------- edits ----------

def safe_path(repo, rel):
    rel = rel.strip().strip("`").replace("\\", "/")
    if not rel or rel.startswith("/") or re.match(r"^[A-Za-z]:", rel):
        raise EditError(f"{rel!r}: paths must be relative to the repo root")
    norm = os.path.normpath(rel)
    if norm.startswith("..") or norm == "." or norm.split(os.sep)[0] == ".git":
        raise EditError(f"{rel!r}: outside the repo or inside .git")
    root = os.path.realpath(repo)
    full = os.path.realpath(os.path.join(root, norm))
    if full != root and not full.startswith(root + os.sep):
        raise EditError(f"{rel!r}: resolves outside the repo")
    return full


def split_edits(text):
    """Returns (prose, edits). Prose is the text with all blocks removed."""
    edits = []
    for m in BLOCK.finditer(text):
        kind, path, body = m.group(1), m.group(2), m.group(3)
        if kind == "NEW":
            edits.append({"op": "new", "path": path, "content": body})
        else:
            pairs = [(a, b) for a, b in PAIR.findall(body)]
            if pairs:
                edits.append({"op": "edit", "path": path, "pairs": pairs})
            else:
                edits.append({"op": "bad", "path": path, "why": "EDIT block without SEARCH/REPLACE"})
    for m in DELETE.finditer(text):
        edits.append({"op": "delete", "path": m.group(1)})
    prose = DELETE.sub("", BLOCK.sub("", text))
    prose = re.sub(r"\n{3,}", "\n\n", prose).strip()
    return prose, edits


def _replace_once(content, search, replace, path):
    if search == "":
        raise EditError(f"{path}: empty SEARCH (use <<<NEW for new files)")
    n = content.count(search)
    if n == 1:
        return content.replace(search, replace, 1)
    if n > 1:
        raise EditError(f"{path}: SEARCH text appears {n} times; include more lines to make it unique")
    # tolerate trailing-space differences
    strip = lambda s: "\n".join(l.rstrip() for l in s.split("\n"))
    c2, s2 = strip(content), strip(search)
    if c2.count(s2) == 1:
        return c2.replace(s2, replace, 1)
    first = search.strip().split("\n")[0][:80]
    raise EditError(f"{path}: SEARCH text not found (starts with {first!r})")


def apply_edits(repo, edits):
    """Applies all edits or none. Returns list of changed paths. Raises EditError with every problem."""
    staged, errors = {}, []
    for e in edits:
        if e["op"] == "bad":
            errors.append(f"{e['path']}: {e['why']}")
            continue
        try:
            full = safe_path(repo, e["path"])
        except EditError as x:
            errors.append(str(x))
            continue
        try:
            if e["op"] == "new":
                if full in staged and staged[full] is not None:
                    errors.append(f"{e['path']}: created twice")
                    continue
                staged[full] = e["content"]
            elif e["op"] == "delete":
                if not os.path.isfile(full):
                    errors.append(f"{e['path']}: can't delete, no such file")
                    continue
                staged[full] = None
            else:
                if full in staged:
                    content = staged[full]
                    if content is None:
                        errors.append(f"{e['path']}: edited after delete")
                        continue
                elif os.path.isfile(full):
                    with open(full, encoding="utf-8", errors="replace") as f:
                        content = f.read()
                else:
                    errors.append(f"{e['path']}: no such file (use <<<NEW to create it)")
                    continue
                for search, replace in e["pairs"]:
                    content = _replace_once(content, search, replace, e["path"])
                staged[full] = content
        except EditError as x:
            errors.append(str(x))
    if errors:
        raise EditError("\n".join(errors))
    changed = []
    for full, content in staged.items():
        if content is None:
            os.remove(full)
        else:
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "w", encoding="utf-8") as f:
                f.write(content)
        changed.append(os.path.relpath(full, os.path.realpath(repo)))
    return changed


# ---------- branches and diffs ----------

def start_branch(repo, name):
    """A fresh branch from the current default-branch head, with a clean tree. Returns the base commit."""
    if git(repo, "status", "--porcelain").strip():
        git(repo, "stash", "push", "--include-untracked", "-m", f"illuminati before {name}")
    base_branch = default_branch(repo)
    git(repo, "checkout", "-q", base_branch)
    base = git(repo, "rev-parse", "HEAD").strip()
    git(repo, "checkout", "-q", "-B", name, base)
    return base


def default_branch(repo):
    ref = git(repo, "symbolic-ref", "-q", "--short", "refs/remotes/origin/HEAD", check=False).strip()
    if ref.startswith("origin/"):
        return ref[len("origin/"):]
    for b in ("main", "master"):
        if git(repo, "rev-parse", "-q", "--verify", b, check=False).strip():
            return b
    return git(repo, "rev-parse", "--abbrev-ref", "HEAD").strip()


def diff(repo, base, context=6):
    git(repo, "add", "-A")
    d = git(repo, "diff", "--cached", f"-U{context}", base)
    stat = git(repo, "diff", "--cached", "--numstat", base)
    files = []
    for line in stat.splitlines():
        parts = line.split("\t")
        if len(parts) == 3:
            files.append({"path": parts[2], "added": parts[0], "removed": parts[1],
                          "sensitive": any(s in parts[2] for s in SENSITIVE)})
    return d, files


# ---------- CLI for the app (clone / pull / push / pr) ----------

def main(argv):
    cmd = argv[0]
    out = {}
    try:
        if cmd == "clone":          # clone OWNER/REPO DIR
            subprocess.run(["gh", "repo", "clone", argv[1], argv[2], "--", "--depth", "200"], check=True)
            out = {"ok": True, "branch": default_branch(argv[2])}
        elif cmd == "pull":         # pull DIR
            b = default_branch(argv[1])
            git(argv[1], "checkout", "-q", b)
            git(argv[1], "pull", "-q", "--ff-only")
            out = {"ok": True, "branch": b, "head": git(argv[1], "log", "-1", "--format=%h %s").strip()}
        elif cmd == "push":         # push DIR BRANCH MESSAGE
            repo, branch, msg = argv[1], argv[2], argv[3]
            git(repo, "checkout", "-q", branch)
            git(repo, "add", "-A")
            if git(repo, "status", "--porcelain").strip():
                git(repo, "-c", "user.name=Illuminati council", "-c", "user.email=illuminati@localhost",
                    "commit", "-q", "-m", msg)
            subprocess.run(["gh", "auth", "setup-git"], check=True, capture_output=True)
            git(repo, "push", "-q", "-u", "origin", branch)
            out = {"ok": True, "branch": branch}
        elif cmd == "pr":           # pr DIR BRANCH TITLE BODY
            repo, branch, title, body = argv[1:5]
            p = subprocess.run(["gh", "pr", "create", "--head", branch, "--base", default_branch(repo),
                                "--title", title, "--body", body], cwd=repo, capture_output=True, text=True)
            if p.returncode != 0:
                raise RuntimeError(p.stderr.strip()[-400:])
            out = {"ok": True, "url": p.stdout.strip().splitlines()[-1]}
        else:
            out = {"ok": False, "error": f"unknown command {cmd}"}
    except Exception as e:  # reported to the app as one JSON line
        out = {"ok": False, "error": str(e)[-500:]}
    print(json.dumps(out))


if __name__ == "__main__":
    main(sys.argv[1:])
